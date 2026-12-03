package com.foremen.service.procurement;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.service.ai.AiFeatureCode;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialCategoryEntity;
import com.foremen.dao.model.MaterialEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ai.GeminiClientFactory;
import com.foremen.service.image.ImageStorage;
import com.google.genai.Client;
import com.google.genai.types.Candidate;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GoogleSearch;
import com.google.genai.types.GroundingChunk;
import com.google.genai.types.Tool;

import jakarta.persistence.EntityManager;

/**
 * Web search and page import for a project material. The material stays on the project.
 * The seller is reused from the global directory when the same name or NIP is already stored.
 */
@Service
public class ProjectMaterialAiService {

    private static final Logger log = LoggerFactory.getLogger(ProjectMaterialAiService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int PAGE_SIZE = 12;
    /** Total time allowed to confirm all found pages, in seconds. */
    private static final long PAGE_CHECK_SECONDS = 6;

    /**
     * The editable product-search instruction. {@code {query}} and {@code {page}} are filled per call.
     * The page-extract prompt stays in code.
     */
    public static final String SEARCH_INSTRUCTION =
            "Use web search. Return a JSON array of up to 12 product pages matching: {query}. "
                    + "Each object is {title,url,snippet,manufacturer,price,seller}. "
                    + "url must be a page from the search results. price is text with the currency. Page "
                    + "{page} (0 is the first page). JSON only.";

    private final EntityManager entityManager;
    private final EstimateAiProperties estimateAi;
    private final ImageStorage images;
    private AiRuntimeConfig aiConfig = AiRuntimeConfig.passthrough();

    public ProjectMaterialAiService(EntityManager entityManager, EstimateAiProperties estimateAi, ImageStorage images) {
        this.entityManager = entityManager;
        this.estimateAi = estimateAi;
        this.images = images;
    }

    @Autowired(required = false)
    void setAiRuntimeConfig(AiRuntimeConfig aiConfig) {
        if (aiConfig != null) {
            this.aiConfig = aiConfig;
        }
    }

    public record Hit(String title, String url, String snippet, String imageUrl, String manufacturer,
            String price, String seller) {
    }

    public record SearchPage(int page, List<Hit> hits) {
    }

    /** Picture bytes for a product page, or null when the page has no usable image. */
    public record ProductImage(String dataUrl) {
    }

    public record Imported(Long materialId, Long sellerId, String sellerName, String model, String photoUrl) {
    }

    public SearchPage search(String query, int page) {
        if (query == null || query.isBlank()) {
            return new SearchPage(page, List.of());
        }
        int pageNo = Math.max(page, 0);
        String prompt = aiConfig.instruction(AiFeatureCode.MATERIAL_ANALOG, SEARCH_INSTRUCTION)
                .replace("{query}", query)
                .replace("{page}", Integer.toString(pageNo));
        Answer answer = ask(prompt, true);
        List<Hit> described = new ArrayList<>();
        try {
            JsonNode node = JSON.readTree(extractJson(answer.text()));
            if (node.isArray()) {
                for (JsonNode item : node) {
                    String url = text(item, "url");
                    if (url == null || !publicHttp(url)) {
                        continue;
                    }
                    described.add(new Hit(text(item, "title"), url, text(item, "snippet"), null,
                            text(item, "manufacturer"), text(item, "price"), text(item, "seller")));
                }
            }
        } catch (Exception ignored) {
            described.clear();
        }
        List<String> pages = answer.pages().isEmpty()
                ? described.stream().map(Hit::url).toList()
                : answer.pages();
        return new SearchPage(page, livePages(pages, described));
    }

    /** Keeps a page only after it answers, and takes the picture from that page's own markup. */
    private List<Hit> livePages(List<String> pages, List<Hit> described) {
        List<String> unique = new ArrayList<>();
        for (String page : pages) {
            if (publicHttp(page) && !unique.contains(page) && unique.size() < PAGE_SIZE) {
                unique.add(page);
            }
        }
        List<Hit> live = new ArrayList<>();
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<Future<Hit>> futures = new ArrayList<>();
            for (String page : unique) {
                futures.add(executor.submit(() -> confirm(page, described)));
            }
            // One shared deadline for all pages: the checks run in parallel, so the wait is bounded by
            // the slowest allowed page, not by the sum of them.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(PAGE_CHECK_SECONDS);
            for (Future<Hit> future : futures) {
                try {
                    long left = Math.max(1, deadline - System.nanoTime());
                    Hit hit = future.get(left, TimeUnit.NANOSECONDS);
                    if (hit != null) {
                        live.add(hit);
                    }
                } catch (Exception ignored) {
                    // A page that does not answer in time is not a result.
                }
            }
        } finally {
            // Close() would wait for every slow page (up to four redirects of six seconds each);
            // interrupt them instead, the answer is already assembled.
            executor.shutdownNow();
        }
        return live;
    }

    private Hit confirm(String pageUrl, List<Hit> described) {
        Opened page = open(pageUrl);
        if (page == null) {
            return null;
        }
        Hit hint = described.stream().filter(item -> sameHost(item.url(), page.finalUrl())).findFirst()
                .orElse(null);
        String image = confirmedImage(page.html(), page.finalUrl());
        JsonNode product = productNode(page.html());
        String title = hint == null ? null : hint.title();
        if (title == null) {
            title = titleOf(page.html());
        }
        String price = firstText(priceOf(product), hint == null ? null : hint.price());
        String seller = firstText(sellerOf(product, page.html(), page.finalUrl()),
                hint == null ? null : hint.seller());
        String manufacturer = firstText(hint == null ? null : hint.manufacturer(), brandOf(product));
        return new Hit(title, page.finalUrl(), hint == null ? null : hint.snippet(), image,
                manufacturer, price, seller);
    }

    private static String firstText(String preferred, String fallback) {
        return preferred != null && !preferred.isBlank() ? preferred : fallback;
    }

    /**
     * Downloads the product picture from the page (Open Graph or Twitter image) and returns it as a
     * data URL. The browser then shows our bytes instead of a third-party address that may not exist.
     */
    public ProductImage image(String pageUrl) {
        Opened page = open(pageUrl);
        if (page == null) {
            return new ProductImage(null);
        }
        String imageUrl = confirmedImage(page.html(), page.finalUrl());
        if (imageUrl == null) {
            return new ProductImage(null);
        }
        try {
            HttpResponse<byte[]> response = http().send(
                    HttpRequest.newBuilder(URI.create(imageUrl)).timeout(Duration.ofSeconds(6))
                            .header("User-Agent", BROWSER).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (body == null || body.length == 0 || body.length > 800_000) {
                return new ProductImage(null);
            }
            String type = imageType(response.headers().firstValue("content-type").orElse(null), body);
            if (type == null) {
                return new ProductImage(null);
            }
            return new ProductImage("data:" + type + ";base64," + Base64.getEncoder().encodeToString(body));
        } catch (Exception ex) {
            return new ProductImage(null);
        }
    }

    @Transactional
    public Imported importUrl(Long projectId, String url) {
        ProjectEntity project = entityManager.find(ProjectEntity.class, projectId);
        if (project == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", projectId);
        }
        String page = fetch(url);
        String raw = ask("Extract a product from this page as JSON {model,sellerName,sellerNip,purchasePrice}. "
                + "sellerNip is digits only or null. JSON only.\n" + page, false).text();
        String model = url;
        String sellerName = host(url);
        String nip = null;
        BigDecimal price = BigDecimal.ZERO;
        try {
            JsonNode node = JSON.readTree(extractJson(raw));
            if (text(node, "model") != null) {
                model = text(node, "model");
            }
            if (text(node, "sellerName") != null) {
                sellerName = text(node, "sellerName");
            }
            nip = digits(text(node, "sellerNip"));
            if (node.hasNonNull("purchasePrice")) {
                price = new BigDecimal(node.get("purchasePrice").asText("0"));
            }
        } catch (Exception ignored) {
            String title = titleOf(page);
            if (title != null) {
                model = title;
            }
        }
        MaterialSellerEntity seller = reuseSeller(sellerName, nip, host(url));
        FinishingMaterialEntity material = new FinishingMaterialEntity();
        material.setProject(project);
        material.setSeller(seller);
        material.setCategory(first(MaterialCategoryEntity.class));
        material.setMaterial(first(MaterialEntity.class));
        material.setUnit(first(MeasurementUnitEntity.class));
        material.setLink(trim(url, 1024));
        String photoKey = null;
        Opened opened = open(url);
        if (opened != null) {
            String imageUrl = confirmedImage(opened.html(), opened.finalUrl());
            if (imageUrl == null) {
                log.warn("Product page has no usable picture: {}", opened.finalUrl());
            }
            photoKey = storePageImage(imageUrl);
            if (model.equals(url)) {
                String title = titleOf(opened.html());
                if (title != null) {
                    model = title;
                }
            }
        }
        material.setModel(trim(model, 255));
        material.setPhoto(photoKey);
        material.setPurchasePrice(price);
        material.setCostNet(price);
        material.setPackageVolume(BigDecimal.ONE);
        material.setActive(true);
        entityManager.persist(material);
        entityManager.flush();
        return new Imported(material.getId(), seller.getId(), seller.getNamePL(), material.getModel(),
                displayUrl(photoKey));
    }

    /**
     * The media bucket is private, so the plain CDN address answers 403. A short-lived signed URL
     * is still our object and is what the browser can show.
     */
    private String displayUrl(String photoKey) {
        if (photoKey == null) {
            return null;
        }
        try {
            String signed = images.signedDownloadUrl(photoKey, 3600);
            if (signed != null && !signed.isBlank()) {
                return signed;
            }
        } catch (RuntimeException ex) {
            log.warn("Signed product picture URL failed: {}", ex.toString());
        }
        return images.toCdnUrl(photoKey);
    }

    /** Downloads the page picture and stores it in our bucket. Returns the object key, or null. */
    private String storePageImage(String imageUrl) {
        if (imageUrl == null || !images.isConfigured()) {
            log.warn("Product picture skipped. configured={} url={}", images.isConfigured(), imageUrl);
            return null;
        }
        try {
            HttpResponse<byte[]> response = http().send(
                    HttpRequest.newBuilder(URI.create(imageUrl)).timeout(Duration.ofSeconds(8))
                            .header("User-Agent", BROWSER).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (body == null || body.length == 0 || body.length > 5_000_000) {
                log.warn("Product picture download empty: {}", imageUrl);
                return null;
            }
            String type = storedType(imageType(response.headers().firstValue("content-type").orElse(null), body));
            if (type == null) {
                log.warn("Product picture type rejected: {} header={}", imageUrl,
                        response.headers().firstValue("content-type").orElse(""));
                return null;
            }
            return images.store(new BytesMultipart(body, type), "finishing-materials");
        } catch (Exception ex) {
            String detail = ex.toString();
            for (Throwable cursor = ex; cursor != null; cursor = cursor.getCause()) {
                if (cursor instanceof com.google.api.client.http.HttpResponseException http
                        && http.getContent() != null && !http.getContent().isBlank()) {
                    detail = http.getContent();
                }
            }
            log.warn("Could not store the product picture from {}: {}", imageUrl, detail);
            return null;
        }
    }

    private MaterialSellerEntity reuseSeller(String name, String nip, String website) {
        if (nip != null) {
            List<MaterialSellerEntity> byNip = entityManager.createQuery(
                    "select s from MaterialSellerEntity s where s.nip = :nip", MaterialSellerEntity.class)
                    .setParameter("nip", nip).setMaxResults(1).getResultList();
            if (!byNip.isEmpty()) {
                return byNip.get(0);
            }
        }
        String normalized = name.toLowerCase(Locale.ROOT);
        List<MaterialSellerEntity> byName = entityManager.createQuery(
                "select s from MaterialSellerEntity s where lower(s.namePL) = :name or lower(s.nameRU) = :name",
                MaterialSellerEntity.class).setParameter("name", normalized).setMaxResults(1).getResultList();
        if (!byName.isEmpty()) {
            return byName.get(0);
        }
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("web-" + Integer.toUnsignedString(name.hashCode()));
        seller.setNameRU(trim(name, 255));
        seller.setNamePL(trim(name, 255));
        seller.setNip(nip);
        seller.setWebsite(trim(website, 255));
        seller.setActive(true);
        entityManager.persist(seller);
        return seller;
    }

    private <T> T first(Class<T> type) {
        List<T> rows = entityManager.createQuery("select e from " + type.getSimpleName() + " e", type)
                .setMaxResults(1).getResultList();
        if (rows.isEmpty()) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.entity.not.found");
        }
        return rows.get(0);
    }

    private record Answer(String text, List<String> pages) {
    }

    private record Opened(String finalUrl, String html) {
    }

    private Answer ask(String prompt, boolean webSearch) {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        if (llm == null || llm.stub() || (blank(llm.apiKey()) && blank(llm.project()))) {
            return new Answer("[]", List.of());
        }
        EstimateAiProperties.Credentials credentials = llm.credentials();
        Client client = GeminiClientFactory.build(llm.apiKey(), llm.project(), llm.location(),
                credentials == null ? null : credentials.path(),
                credentials == null ? null : credentials.location());
        try {
            GenerateContentConfig.Builder config = GenerateContentConfig.builder();
            if (webSearch) {
                config.tools(List.of(Tool.builder().googleSearch(GoogleSearch.builder().build()).build()));
            }
            String fallback = llm.model() == null || llm.model().isBlank() ? "gemini-2.5-flash" : llm.model();
            GenerateContentResponse response = client.models.generateContent(
                    aiConfig.model(AiFeatureCode.MATERIAL_ANALOG, fallback),
                    prompt, config.build());
            return new Answer(response.text() == null ? "[]" : response.text(), sources(response));
        } catch (Exception ex) {
            return new Answer("[]", List.of());
        }
    }

    private static List<String> sources(GenerateContentResponse response) {
        List<String> pages = new ArrayList<>();
        if (response.candidates().isEmpty()) {
            return pages;
        }
        for (Candidate candidate : response.candidates().get()) {
            candidate.groundingMetadata().ifPresent(meta -> meta.groundingChunks().ifPresent(chunks -> {
                for (GroundingChunk chunk : chunks) {
                    chunk.web().flatMap(web -> web.uri()).ifPresent(uri -> {
                        if (!pages.contains(uri)) {
                            pages.add(uri);
                        }
                    });
                }
            }));
        }
        return pages;
    }

    /** Follows redirects and keeps the page only when the final address answers. */
    private Opened open(String url) {
        if (!publicHttp(url)) {
            return null;
        }
        URI current = URI.create(url);
        try {
            HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(4)).build();
            for (int hop = 0; hop < 4; hop++) {
                if (!publicHttp(current.toString())) {
                    return null;
                }
                HttpResponse<String> response = client.send(
                        HttpRequest.newBuilder(current).timeout(Duration.ofSeconds(6))
                                .header("User-Agent", BROWSER).header("Accept", "text/html").GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    String location = response.headers().firstValue("location").orElse(null);
                    if (location == null || location.isBlank()) {
                        return null;
                    }
                    current = current.resolve(location.trim());
                    continue;
                }
                if (status < 200 || status >= 300) {
                    return null;
                }
                String html = response.body() == null ? "" : response.body();
                if (html.length() > 120_000) {
                    html = html.substring(0, 120_000);
                }
                return new Opened(current.toString(), html);
            }
        } catch (Exception ex) {
            return null;
        }
        return null;
    }

    private String confirmedImage(String html, String pageUrl) {
        String found = metaImage(html);
        if (found == null) {
            return null;
        }
        String image = URI.create(pageUrl).resolve(found.trim()).toString();
        if (!publicHttp(image)) {
            return null;
        }
        try {
            HttpResponse<byte[]> response = http().send(
                    HttpRequest.newBuilder(URI.create(image)).timeout(Duration.ofSeconds(6))
                            .header("User-Agent", BROWSER).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300 || body == null || body.length < 32) {
                return null;
            }
            return imageType(response.headers().firstValue("content-type").orElse(null), body) == null
                    ? null : image;
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean sameHost(String left, String right) {
        String a = shopHost(left);
        String b = shopHost(right);
        return a != null && a.equals(b);
    }

    private static String shopHost(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return null;
            }
            host = host.toLowerCase(Locale.ROOT);
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (Exception ex) {
            return null;
        }
    }

    /** Price printed on the page (schema.org or a product meta tag), with its currency when present. */
    private static String priceOf(JsonNode product) {
        JsonNode offers = offersOf(product);
        String amount = offers == null ? null : firstText(text(offers, "price"), text(offers, "lowPrice"));
        if (amount == null) {
            return null;
        }
        String currency = text(offers, "priceCurrency");
        return currency == null ? amount : amount + " " + currency;
    }

    private static String sellerOf(JsonNode product, String html, String pageUrl) {
        String site = metaContent(html, "og:site_name");
        if (site != null) {
            return site;
        }
        JsonNode offers = offersOf(product);
        if (offers != null && offers.get("seller") != null && offers.get("seller").isObject()) {
            String name = text(offers.get("seller"), "name");
            if (name != null) {
                return name;
            }
        }
        return shopHost(pageUrl);
    }

    private static String brandOf(JsonNode product) {
        if (product == null || product.get("brand") == null) {
            return null;
        }
        JsonNode brand = product.get("brand");
        return brand.isObject() ? text(brand, "name") : text(product, "brand");
    }

    private static JsonNode offersOf(JsonNode product) {
        if (product == null || product.get("offers") == null) {
            return null;
        }
        JsonNode offers = product.get("offers");
        if (offers.isArray()) {
            return offers.isEmpty() ? null : offers.get(0);
        }
        return offers.isObject() ? offers : null;
    }

    private static JsonNode productNode(String html) {
        Matcher scripts = Pattern.compile(
                "<script[^>]+type\\s*=\\s*['\"]application/ld\\+json['\"][^>]*>(.*?)</script>",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        while (scripts.find()) {
            try {
                JsonNode found = findProduct(JSON.readTree(scripts.group(1).trim()));
                if (found != null) {
                    return found;
                }
            } catch (Exception ignored) {
                // The next script block may still be valid product data.
            }
        }
        return null;
    }

    private static JsonNode findProduct(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                JsonNode found = findProduct(item);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        if (!node.isObject()) {
            return null;
        }
        if (node.has("@graph")) {
            JsonNode found = findProduct(node.get("@graph"));
            if (found != null) {
                return found;
            }
        }
        return isProduct(node) ? node : null;
    }

    private static boolean isProduct(JsonNode node) {
        JsonNode type = node.get("@type");
        if (type == null) {
            return false;
        }
        if (type.isArray()) {
            for (JsonNode item : type) {
                if (item.asText("").toLowerCase(Locale.ROOT).contains("product")) {
                    return true;
                }
            }
            return false;
        }
        return type.asText("").toLowerCase(Locale.ROOT).contains("product");
    }

    private static String metaContent(String html, String property) {
        String quoted = Pattern.quote(property);
        Matcher tag = Pattern.compile(
                "<meta[^>]+(?:property|name)\\s*=\\s*['\"]" + quoted + "['\"][^>]*>",
                Pattern.CASE_INSENSITIVE).matcher(html);
        if (tag.find()) {
            Matcher content = CONTENT.matcher(tag.group());
            if (content.find()) {
                return content.group(1).trim();
            }
        }
        Matcher reversed = Pattern.compile(
                "<meta[^>]+content\\s*=\\s*['\"]([^'\"]+)['\"][^>]+(?:property|name)\\s*=\\s*['\"]" + quoted + "['\"]",
                Pattern.CASE_INSENSITIVE).matcher(html);
        return reversed.find() ? reversed.group(1).trim() : null;
    }

    private static String storedType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case "image/jpeg", "image/jpg" -> "image/jpeg";
            case "image/png" -> "image/png";
            case "image/webp" -> "image/webp";
            default -> null;
        };
    }

    private static final String BROWSER = "Mozilla/5.0 (compatible; Foremen/1.0)";
    private static final Pattern META_IMAGE = Pattern.compile(
            "<meta[^>]+(?:property|name)\\s*=\\s*['\"](?:og:image|twitter:image)['\"][^>]*>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTENT = Pattern.compile(
            "content\\s*=\\s*['\"]([^'\"]+)['\"]", Pattern.CASE_INSENSITIVE);

    private String imageFromPage(String pageUrl) {
        try {
            HttpResponse<String> response = http().send(
                    HttpRequest.newBuilder(URI.create(pageUrl)).timeout(Duration.ofSeconds(6))
                            .header("User-Agent", BROWSER).header("Accept", "text/html").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            String html = response.body() == null ? "" : response.body();
            if (html.length() > 40_000) {
                html = html.substring(0, 40_000);
            }
            String found = metaImage(html);
            if (found == null) {
                return null;
            }
            URI resolved = URI.create(pageUrl).resolve(found.trim());
            String image = resolved.toString();
            return publicHttp(image) ? image : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String metaImage(String html) {
        Matcher tags = META_IMAGE.matcher(html);
        if (!tags.find()) {
            return null;
        }
        Matcher content = CONTENT.matcher(tags.group());
        return content.find() ? content.group(1) : null;
    }

    private static HttpClient http() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(4)).build();
    }

    private static boolean publicHttp(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                return false;
            }
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            return !host.equals("localhost") && !host.endsWith(".local") && !host.equals("127.0.0.1")
                    && !host.equals("0.0.0.0") && !host.startsWith("10.") && !host.startsWith("192.168.")
                    && !host.startsWith("172.16.");
        } catch (Exception ex) {
            return false;
        }
    }

    private static String imageType(String header, byte[] body) {
        if (header != null) {
            String type = header.toLowerCase(Locale.ROOT);
            int semi = type.indexOf(';');
            if (semi >= 0) {
                type = type.substring(0, semi).trim();
            }
            if (type.startsWith("image/") && !type.contains("svg")) {
                return type;
            }
        }
        if (body.length >= 3 && (body[0] & 0xff) == 0xff && (body[1] & 0xff) == 0xd8) {
            return "image/jpeg";
        }
        if (body.length >= 4 && body[0] == (byte) 0x89 && body[1] == 0x50 && body[2] == 0x4e) {
            return "image/png";
        }
        return null;
    }

    private static String fetch(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "Foremen")
                    .GET().build();
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body() == null ? "" : response.body();
            return body.length() > 12000 ? body.substring(0, 12000) : body;
        } catch (Exception ex) {
            return url;
        }
    }

    private static String titleOf(String html) {
        int start = html.toLowerCase(Locale.ROOT).indexOf("<title>");
        int end = html.toLowerCase(Locale.ROOT).indexOf("</title>");
        if (start < 0 || end <= start) {
            return null;
        }
        return html.substring(start + 7, end).trim();
    }

    private static String extractJson(String raw) {
        int array = raw.indexOf('[');
        int object = raw.indexOf('{');
        int start = array >= 0 && (object < 0 || array < object) ? array : object;
        if (start < 0) {
            return "[]";
        }
        char open = raw.charAt(start);
        char close = open == '[' ? ']' : '}';
        int end = raw.lastIndexOf(close);
        return end > start ? raw.substring(start, end + 1) : "[]";
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String digits(String value) {
        if (value == null) {
            return null;
        }
        String digits = value.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }

    private static String host(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? url : host;
        } catch (Exception ex) {
            return url;
        }
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** In-memory upload so a downloaded product picture can go through {@link ImageStorage}. */
    private static final class BytesMultipart implements MultipartFile {
        private final byte[] body;
        private final String contentType;

        private BytesMultipart(byte[] body, String contentType) {
            this.body = body;
            this.contentType = contentType;
        }

        @Override
        public String getName() {
            return "photo";
        }

        @Override
        public String getOriginalFilename() {
            return "photo";
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public boolean isEmpty() {
            return body.length == 0;
        }

        @Override
        public long getSize() {
            return body.length;
        }

        @Override
        public byte[] getBytes() {
            return body;
        }

        @Override
        public java.io.InputStream getInputStream() {
            return new java.io.ByteArrayInputStream(body);
        }

        @Override
        public void transferTo(java.io.File dest) throws java.io.IOException {
            java.nio.file.Files.write(dest.toPath(), body);
        }
    }
}
