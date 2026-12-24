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
import com.foremen.dao.model.MaterialTypeEntity;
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
            // R3: a plain-language request. Asked for JSON, the model answered from memory without searching and
            // invented shop addresses; the links are taken from the search results (grounding), not from the text.
            "Find product pages in online shops in Poland for: {query}. Translate the name into Polish first if "
                    + "needed. Pick about 10 specific products (brand and model) that match, and run a separate "
                    + "Google search in Polish for each one, like '<brand> <model> cena'. Use only product pages of "
                    + "Polish shops (.pl domains, prices in zł), never category pages and never Russian or other "
                    + "foreign sites. Batch {page}: choose other products than earlier batches. List each product "
                    + "page you found with its shop and price.";

    /** FOR-11-07b bug-report R2 #16: number of unique links one analog search collects. */
    public static final int LINK_LIMIT = 20;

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

    /** {@code price}: the shop price (gross, PLN) found on the page, or null (R4 #22). */
    public record Imported(Long materialId, Long sellerId, String sellerName, String model, String photoUrl,
            BigDecimal price) {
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

    /**
     * FOR-11-07b bug-report R2 #16, stage 1: only links and titles from one light grounded search call (two batches at
     * most, until {@link #LINK_LIMIT} unique pages). Nothing is opened here, so the links are shown at once.
     */
    public List<AnalogLink> searchLinks(String query) {
        List<AnalogLink> links = new ArrayList<>();
        for (int batch = 0; batch < 2 && links.size() < LINK_LIMIT; batch++) {
            for (AnalogLink link : searchLinks(query, batch)) {
                if (links.size() < LINK_LIMIT && links.stream().noneMatch(l -> l.url().equals(link.url()))) {
                    links.add(link);
                }
            }
        }
        return links;
    }

    /** One batch of {@link #searchLinks(String)}: a single grounded call (R2 #16). */
    public List<AnalogLink> searchLinks(String query, int batch) {
        List<AnalogLink> links = new ArrayList<>();
        if (query == null || query.isBlank()) {
            return links;
        }
        {
            String prompt = aiConfig.instruction(AiFeatureCode.MATERIAL_ANALOG, SEARCH_INSTRUCTION)
                    .replace("{query}", query)
                    .replace("{page}", Integer.toString(batch));
            Answer answer = ask(prompt, true);
            List<AnalogLink> described = new ArrayList<>();
            try {
                JsonNode node = JSON.readTree(extractJson(answer.text()));
                if (node.isArray()) {
                    for (JsonNode item : node) {
                        String url = text(item, "url");
                        if (url != null && publicHttp(url)) {
                            String shop = firstText(text(item, "shop"), shopHost(url));
                            described.add(new AnalogLink(text(item, "title"), url, shop));
                        }
                    }
                }
            } catch (Exception ignored) {
                described.clear();
            }
            // Grounded pages are the real search results; the model's own urls fill in when there are none.
            List<AnalogLink> found = new ArrayList<>();
            for (int i = 0; i < answer.pages().size(); i++) {
                // A grounding title is the shop's domain (the url is a Google redirect).
                String domain = i < answer.titles().size() ? answer.titles().get(i) : null;
                String shop = domainLike(domain) ? domain.toLowerCase(Locale.ROOT) : null;
                AnalogLink same = shop == null ? null : described.stream()
                        .filter(d -> d.shop() != null && sameShop(d.shop(), shop)).findFirst().orElse(null);
                found.add(new AnalogLink(same != null ? same.title() : domain, answer.pages().get(i), shop));
            }
            log.debug("Analog search batch {}: {} grounded pages, {} model links", batch, answer.pages().size(),
                    described.size());
            if (found.isEmpty()) {
                found = described;
            }
            // R3 #2: Polish shops only; a link whose shop is still unknown is checked after the redirect (stage 2).
            found.removeIf(l -> l.shop() != null && !polishShop(l.shop()));
            for (AnalogLink link : found) {
                if (links.size() >= LINK_LIMIT) {
                    break;
                }
                if (publicHttp(link.url()) && links.stream().noneMatch(l -> l.url().equals(link.url()))) {
                    links.add(link);
                }
            }
        }
        return links;
    }

    /** A link found by the search, before its page is opened; {@code shop} is the shop domain when known. */
    public record AnalogLink(String title, String url, String shop) {
        public AnalogLink(String title, String url) {
            this(title, url, null);
        }
    }

    private static boolean domainLike(String s) {
        return s != null && !s.isBlank() && !s.contains(" ") && s.contains(".");
    }

    private static boolean sameShop(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        String y = b.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        return x.equals(y) || x.endsWith("." + y) || y.endsWith("." + x);
    }

    /** R3 #2: a shop in Poland — the domain ends with {@code .pl}. */
    static boolean polishShop(String hostOrDomain) {
        if (hostOrDomain == null) {
            return false;
        }
        String h = hostOrDomain.toLowerCase(Locale.ROOT).trim();
        return h.endsWith(".pl");
    }

    /**
     * Stage 2: opens the page (redirects followed), keeps it only when it answers, and takes the picture address and
     * the price from its own markup. {@code null} when the page does not answer.
     */
    public Hit enrich(AnalogLink link) {
        Opened page = openPage(link.url(), 600_000);
        if (page == null) {
            return null; // the redirect could not be followed at all
        }
        String host = shopHost(page.finalUrl());
        if (!polishShop(host)) {
            return null; // R3 #2: not a Polish shop
        }
        if (page.status() == 404 || page.status() == 410) {
            return null; // R3: a dead page (often an address the model made up)
        }
        if (page.html() == null) {
            // The shop refused the page (bot protection, error): a plain link with its real address and shop.
            return new Hit(link.title(), page.finalUrl(), null, null, null, null, host);
        }
        JsonNode product = productNode(page.html());
        // R3 #3: the picture address only (og/twitter image, schema.org image, image_src); its bytes are fetched
        // and checked when the row is shown, so the page is not downloaded twice.
        String image = imageCandidate(page.html(), product, page.finalUrl());
        String price = tidyPrice(firstText(priceOf(product), metaPrice(page.html())));
        String name = product == null ? null : text(product, "name");
        String title = firstText(name, link.title() == null || !link.title().contains(" ")
                ? firstText(metaContent(page.html(), "og:title"), firstText(titleOf(page.html()), link.title()))
                : link.title());
        String manufacturer = unescape(firstText(brandOf(product), metaBrand(page.html())));
        String seller = unescape(firstText(sellerOf(product, page.html(), page.finalUrl()), host));
        if (seller == null || seller.length() > 30
                || seller.matches("(?i)main website|default store view|home|strona główna")) {
            seller = host; // a placeholder or a page title in place of the shop name
        }
        return new Hit(unescape(title), page.finalUrl(), null, image, manufacturer, price, seller);
    }

    private String imageCandidate(String html, JsonNode product, String pageUrl) {
        String found = metaImage(html);
        if (found == null && product != null && product.get("image") != null) {
            JsonNode img = product.get("image");
            if (img.isArray() && !img.isEmpty()) {
                img = img.get(0);
            }
            found = img.isObject() ? firstText(text(img, "url"), text(img, "contentUrl")) : img.asText(null);
        }
        if (found == null) {
            Matcher m = Pattern.compile("<link[^>]+rel\\s*=\\s*['\"]image_src['\"][^>]*href\\s*=\\s*['\"]([^'\"]+)['\"]",
                    Pattern.CASE_INSENSITIVE).matcher(html);
            if (m.find()) {
                found = m.group(1);
            }
        }
        if (found == null) {
            Matcher m = Pattern.compile("itemprop\\s*=\\s*['\"]image['\"][^>]*(?:content|src)\\s*=\\s*['\"]([^'\"]+)['\"]",
                    Pattern.CASE_INSENSITIVE).matcher(html);
            if (m.find()) {
                found = m.group(1);
            }
        }
        if (found == null || found.isBlank()) {
            return null;
        }
        try {
            String image = URI.create(pageUrl).resolve(found.trim().replace(" ", "%20")).toString();
            return publicHttp(image) ? image : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static final Pattern SHOWN_PRICE = Pattern.compile(
            "class\\s*=\\s*['\"][^'\"]*(?:main-price|product-price|price__value|current-price|price-value|price-gross"
                    + "|product__price|projector_price_value)[^'\"]*['\"][^>]*>\\s*(?:<[^>]+>\\s*)*"
                    + "([0-9][0-9\\s\\u00a0]*,[0-9]{2})\\s*(?:&nbsp;|\\u00a0|\\s)*zł",
            Pattern.CASE_INSENSITIVE);

    /** The price printed in a price element of the page ({@code 458,86 zł}); a zero (empty basket) is skipped. */
    static String shownPrice(String html) {
        Matcher m = SHOWN_PRICE.matcher(html);
        while (m.find()) {
            String amount = m.group(1).replaceAll("[\\s\\u00a0]", "").replace(',', '.');
            try {
                if (new java.math.BigDecimal(amount).signum() > 0) {
                    return amount + " PLN";
                }
            } catch (NumberFormatException ignored) {
                // not a number: try the next element
            }
        }
        return null;
    }

    private static final java.util.Map<String, String> ENTITIES = java.util.Map.of("amp", "&", "quot", "\"",
            "apos", "'", "lt", "<", "gt", ">", "nbsp", " ", "oacute", "ó", "Oacute", "Ó", "ndash", "–", "mdash", "—");

    /** Decodes the HTML entities a shop leaves in its title or site name ({@code &oacute;}, {@code &#322;}). */
    static String unescape(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s;
        }
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String e = m.group(1);
            String r;
            try {
                r = e.startsWith("#x") ? new String(Character.toChars(Integer.parseInt(e.substring(2), 16)))
                        : e.startsWith("#") ? new String(Character.toChars(Integer.parseInt(e.substring(1))))
                        : ENTITIES.getOrDefault(e, m.group());
            } catch (IllegalArgumentException ex) {
                r = m.group();
            }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString().trim();
    }

    /** {@code 273.170000 PLN} → {@code 273.17 PLN}; a price that is not a plain number stays as it is. */
    static String tidyPrice(String price) {
        if (price == null) {
            return null;
        }
        Matcher m = Pattern.compile("^\\s*([0-9]+(?:[.,][0-9]+)?)\\s*(.*)$").matcher(price);
        if (!m.matches()) {
            return price;
        }
        try {
            java.math.BigDecimal amount = new java.math.BigDecimal(m.group(1).replace(',', '.'))
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            if (amount.signum() <= 0) {
                return null;
            }
            String unit = m.group(2).isBlank() ? "PLN" : m.group(2).trim();
            return amount.toPlainString() + " " + unit;
        } catch (NumberFormatException ex) {
            return price;
        }
    }

    /** The brand in microdata or a meta tag, used when the page has no schema.org product. */
    static String metaBrand(String html) {
        String brand = metaContent(html, "product:brand");
        if (brand == null) {
            Matcher m = Pattern.compile("itemprop\\s*=\\s*['\"]brand['\"][^>]*content\\s*=\\s*['\"]([^'\"]+)['\"]",
                    Pattern.CASE_INSENSITIVE).matcher(html);
            if (m.find()) {
                brand = m.group(1).trim();
            }
        }
        return brand == null || brand.isBlank() ? null : brand;
    }

    /** {@code product:price:amount} (+ currency) meta tags, used when the page has no schema.org offer. */
    private static String metaPrice(String html) {
        String amount = metaContent(html, "product:price:amount");
        if (amount == null) {
            amount = metaContent(html, "og:price:amount");
        }
        if (amount == null) {
            Matcher m = Pattern.compile("itemprop\\s*=\\s*['\"]price['\"][^>]*content\\s*=\\s*['\"]([0-9][0-9.,\\s]*)['\"]",
                    Pattern.CASE_INSENSITIVE).matcher(html);
            if (m.find()) {
                amount = m.group(1).trim();
                return amount + " PLN";
            }
        }
        if (amount == null) {
            return shownPrice(html);
        }
        String currency = firstText(metaContent(html, "product:price:currency"), metaContent(html, "og:price:currency"));
        return currency == null ? amount : amount + " " + currency;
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
        return imageBytes(imageUrl);
    }

    /** R2 #16: the picture at a known address as a data URL (no page download); null when not an image. */
    public ProductImage imageBytes(String imageUrl) {
        return imageBytes(imageUrl, null);
    }

    /** Same, sending the product page as the referer (shops that refuse hot-linked pictures). */
    public ProductImage imageBytes(String imageUrl, String pageUrl) {
        if (!publicHttp(imageUrl)) {
            return new ProductImage(null);
        }
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(imageUrl)).timeout(Duration.ofSeconds(6))
                    .header("User-Agent", BROWSER).header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
            if (pageUrl != null && publicHttp(pageUrl)) {
                request.header("Referer", pageUrl);
            }
            HttpResponse<byte[]> response = http().send(
                    request.GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            byte[] body = response.body();
            if (body == null || body.length == 0 || body.length > 3_000_000) {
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
        // R4 #22: the page is opened like a browser first; a shop that does not serve it is an error the user sees
        // (no material is created from an error page).
        Opened first = openPage(url, 600_000);
        if (first == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.unreachable");
        }
        if (first.html() == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.refused",
                    first.status());
        }
        return importHtml(project, first.finalUrl(), first.html());
    }

    /**
     * FOR-11-07b bug-report R6 #26 (bookmarklet): the product page as the user's own browser sees it — its address
     * and the HTML (structured data, meta tags and visible text) the bookmarklet collected. Used for shops that
     * refuse our server (403).
     */
    @Transactional
    public Imported importPage(Long projectId, String url, String html) {
        ProjectEntity project = project(projectId);
        if (html == null || html.isBlank()) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.empty");
        }
        String link = url != null && publicHttp(url) ? url : null;
        return importHtml(project, link, html.length() > 2_000_000 ? html.substring(0, 2_000_000) : html);
    }

    /**
     * FOR-11-02 R7 #1: a material from the fields the user typed (price by hand), without fetching a page. The link,
     * when given and public, is kept; the seller falls back to the link host. {@code price} is the shop gross.
     */
    @Transactional
    public Imported importManual(Long projectId, String url, String model, String sellerName, BigDecimal price) {
        ProjectEntity project = project(projectId);
        String link = url != null && publicHttp(url.strip()) ? url.strip() : null;
        if (blank(model) && link == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.empty");
        }
        if (price != null && price.signum() < 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.invalid.field.name", "price");
        }
        String seller = blank(sellerName) ? null : sellerName.strip();
        Extracted fields = new Extracted(blank(model) ? null : model.strip(), null, seller, null, price, link, null);
        return createMaterial(project, link, fields, null);
    }
    /** Mime types the model reads as they are (pictures and PDF). */
    private static final java.util.Set<String> INLINE_TYPES = java.util.Set.of("image/png", "image/jpeg", "image/webp", "image/gif",
            "image/heic", "image/heif", "application/pdf");

    /**
     * FOR-11-07b bug-report R6 #26 (file): any file about the product — a screenshot or photo, a PDF, a text file, an
     * office document (docx / xlsx / pptx / odt / ods), a saved web page. Pictures and PDF go to the model as they
     * are; the other files are read as text first. A picture also becomes the material photo.
     */
    @Transactional
    public Imported importFile(Long projectId, String fileName, String mimeType, byte[] bytes, String url) {
        ProjectEntity project = project(projectId);
        if (bytes == null || bytes.length == 0) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.empty");
        }
        String type = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT).split(";")[0].trim();
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String link = url != null && publicHttp(url) ? url : null;
        if (type.startsWith("text/html") || name.endsWith(".html") || name.endsWith(".htm")
                || name.endsWith(".mhtml") || name.endsWith(".mht")) {
            return importHtml(project, link, new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
        }
        String photoKey = null;
        String raw;
        if (INLINE_TYPES.contains(type) || name.matches(".*\\.(png|jpe?g|webp|gif|pdf)$")) {
            String inline = !type.isEmpty() && INLINE_TYPES.contains(type) ? type
                    : name.endsWith(".pdf") ? "application/pdf"
                    : name.endsWith(".png") ? "image/png" : name.endsWith(".webp") ? "image/webp"
                    : name.endsWith(".gif") ? "image/gif" : "image/jpeg";
            raw = askWithFile(extractPrompt() + " The attachment is a screenshot, photo or document about the product.",
                    inline, bytes);
            if (inline.startsWith("image/") && images.isConfigured()) {
                String stored = storedType(imageType(inline, bytes));
                if (stored != null && bytes.length <= 5_000_000) {
                    try {
                        photoKey = images.store(new BytesMultipart(bytes, stored), "finishing-materials");
                    } catch (Exception ex) {
                        log.warn("Could not store the uploaded picture: {}", ex.toString());
                    }
                }
            }
        } else {
            String text = OfficeText.extract(name, type, bytes);
            if (text == null || text.isBlank()) {
                throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.unreadable");
            }
            raw = ask(extractPrompt() + "\n" + (text.length() > 15_000 ? text.substring(0, 15_000) : text), false).text();
        }
        Extracted fields = parseExtracted(raw, link, null);
        if (link == null && fields.url() != null && publicHttp(fields.url())) {
            link = fields.url();
        }
        return createMaterial(project, link, fields, photoKey);
    }

    /** The extraction prompt of an import (stays in code, like the page-extract prompt). */
    private static final String EXTRACT_PROMPT = "Extract a product from this page as JSON {model,manufacturer,"
            + "sellerName,sellerNip,purchasePrice,url,type}. purchasePrice is the gross price in PLN as a number; url is the "
            + "product page address when it is shown; sellerNip is digits only or null. JSON only.";

    /** What an import read about the product; {@code typeName} is the model's material type name (FOR-05-15). */
    private record Extracted(String model, String manufacturer, String sellerName, String nip, BigDecimal price,
                             String url, String typeName) {
    }

    /** The extraction prompt plus the names of the active material types the model must pick from (FOR-05-15 R6.1). */
    private String extractPrompt() {
        List<String> names = new java.util.ArrayList<>();
        try {
            for (MaterialTypeEntity t : entityManager.createQuery(
                    "select t from MaterialTypeEntity t where t.active = true", MaterialTypeEntity.class)
                    .getResultList()) {
                if (t.getNamePL() != null) {
                    names.add(t.getNamePL());
                }
            }
        } catch (RuntimeException ignored) {
            // no type list: the model answers freely and the match below may find nothing
        }
        return names.isEmpty() ? EXTRACT_PROMPT
                : EXTRACT_PROMPT + " type is the product's material type, exactly one of: " + String.join("; ", names)
                        + " (or null).";
    }

    /** FOR-05-15 (R6.1): the active {@link MaterialTypeEntity} whose RU or PL name equals {@code name}, or null. */
    MaterialTypeEntity matchMaterialType(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        List<MaterialTypeEntity> found = entityManager.createQuery(
                "select t from MaterialTypeEntity t where t.active = true and (lower(t.nameRU) = :n or lower(t.namePL) = :n)",
                MaterialTypeEntity.class).setParameter("n", name.strip().toLowerCase()).setMaxResults(1)
                .getResultList();
        return found.isEmpty() ? null : found.get(0);
    }

    private Extracted parseExtracted(String raw, String link, String fallbackTitle) {
        String model = null;
        String sellerName = null;
        String nip = null;
        String manufacturer = null;
        String url = null;
        String typeName = null;
        BigDecimal price = BigDecimal.ZERO;
        try {
            JsonNode node = JSON.readTree(extractJson(raw));
            model = text(node, "model");
            sellerName = text(node, "sellerName");
            nip = digits(text(node, "sellerNip"));
            manufacturer = text(node, "manufacturer");
            url = text(node, "url");
            typeName = text(node, "type");
            if (node.hasNonNull("purchasePrice")) {
                BigDecimal parsed = amountOf(tidyPrice(node.get("purchasePrice").asText("0").replace(",", ".")));
                price = parsed == null ? BigDecimal.ZERO : parsed;
            }
        } catch (Exception ignored) {
            // the fallbacks below apply
        }
        if (model == null) {
            model = firstText(fallbackTitle, link);
        }
        return new Extracted(model, manufacturer, sellerName, nip, price, url, typeName);
    }

    /** The import of a product page's HTML (opened by our server, or sent by the user's browser). */
    private Imported importHtml(ProjectEntity project, String url, String html) {
        PageRead read = readHtml(url, html, true);
        return createMaterial(project, read.link(), read.fields(), read.photoKey());
    }
    /** What was read of a product page: the product fields (manufacturer resolved) and the stored picture key. */
    private record PageRead(String link, Extracted fields, String photoKey) {
    }
    /** What {@link #fillFromUrl} changed on an existing material. */
    public record Filled(boolean producer, boolean photo) {
        public boolean any() {
            return producer || photo;
        }
    }
    /** True while the material lacks a producer or a picture (FOR-05-04d 3.2: nothing to do otherwise). */
    @Transactional(readOnly = true)
    public boolean needsLinkFill(Long materialId) {
        FinishingMaterialEntity material = materialId == null ? null
                : entityManager.find(FinishingMaterialEntity.class, materialId);
        return material != null && (material.getProducer() == null || material.getPhoto() == null
                || material.getPhoto().isBlank());
    }
    /**
     * FOR-05-04d 3.2: the same product-page read as {@link #importUrl}, applied to an existing material: fills the
     * producer and the picture that are still empty, and creates no new material, seller or position.
     */
    @Transactional
    public Filled fillFromUrl(Long materialId, String url) {
        FinishingMaterialEntity material = materialId == null ? null
                : entityManager.find(FinishingMaterialEntity.class, materialId);
        if (material == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", materialId);
        }
        boolean needProducer = material.getProducer() == null;
        boolean needPhoto = material.getPhoto() == null || material.getPhoto().isBlank();
        if (!needProducer && !needPhoto) {
            return new Filled(false, false);
        }
        Opened first = openPage(url, 600_000);
        if (first == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.unreachable");
        }
        if (first.html() == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.refused",
                    first.status());
        }
        PageRead read = readHtml(first.finalUrl(), first.html(), needPhoto);
        boolean producerFilled = false;
        boolean photoFilled = false;
        String manufacturer = read.fields().manufacturer();
        if (needProducer && manufacturer != null && !manufacturer.isBlank()) {
            material.setProducer(reuseProducer(manufacturer.strip()));
            producerFilled = true;
        }
        if (needPhoto && read.photoKey() != null) {
            material.setPhoto(read.photoKey());
            photoFilled = true;
        }
        if (producerFilled || photoFilled) {
            entityManager.flush();
        }
        return new Filled(producerFilled, photoFilled);
    }
    /** Extracts the product of a page and, when asked, downloads its picture into our bucket. */
    private PageRead readHtml(String url, String html, boolean storePicture) {
        String page = pageText(html);
        // FOR-11-07b bug-report R2 #16, stage 3: the manufacturer and the seller are parsed only here.
        String raw = ask(extractPrompt() + "\n" + page, false).text();
        JsonNode product = productNode(html);
        String pageTitle = firstText(product == null ? null : text(product, "name"), titleOf(html));
        Extracted fields = parseExtracted(raw, url, pageTitle == null ? null : unescape(pageTitle));
        String link = url;
        if (link == null && fields.url() != null && publicHttp(fields.url())) {
            link = fields.url();
        }
        String photoKey = null;
        if (storePicture) {
            String imageUrl = link == null ? null : imageCandidate(html, product, link);
            if (imageUrl == null) {
                log.warn("Product page has no usable picture: {}", link);
            }
            photoKey = storePageImage(imageUrl);
        }
        String manufacturer = fields.manufacturer() != null ? fields.manufacturer()
                : unescape(firstText(brandOf(product), metaBrand(html)));
        BigDecimal price = fields.price();
        if (price.signum() <= 0) {
            // R4 #22: the price printed on the page when the model found none.
            BigDecimal shown = amountOf(tidyPrice(firstText(priceOf(product), metaPrice(html))));
            if (shown != null) {
                price = shown;
            }
        }
        if (price.signum() > 0 && pageShowsNetPrice(product, html)) {
            // FOR-11-02 Round 8 #1 (b): a B2B shop prints net; restate it as the gross the model works with.
            BigDecimal gross = ShopPriceMath.grossFromNet(price, ShopPriceMath.SHOP_VAT_PERCENT);
            log.info("Page price {} is net (markup), restated as gross {}: {}", price, gross, link);
            price = gross;
        }
        return new PageRead(link, new Extracted(fields.model(), manufacturer, fields.sellerName(),
                fields.nip(), price, fields.url(), fields.typeName()), photoKey);
    }

    private static final Pattern NETTO_MARK = Pattern.compile(
            "[0-9][0-9\\s\\u00a0.,]*(?:zł|PLN|&nbsp;)?\\s*(?:<[^>]*>\\s*)*(?:&nbsp;|\\s)*netto",
            Pattern.CASE_INSENSITIVE);

    /**
     * True when the page says its price is net: schema.org {@code priceSpecification.valueAddedTaxIncluded = false},
     * or a "netto" marker next to an amount on a page that shows no "brutto" at all. Anything else is gross.
     */
    static boolean pageShowsNetPrice(JsonNode product, String html) {
        JsonNode offers = offersOf(product);
        JsonNode spec = offers == null ? null : offers.get("priceSpecification");
        if (spec != null && spec.isArray() && !spec.isEmpty()) {
            spec = spec.get(0);
        }
        JsonNode included = spec == null ? null : spec.get("valueAddedTaxIncluded");
        if (included != null && !included.isNull()) {
            return "false".equalsIgnoreCase(included.asText());
        }
        if (html == null || html.toLowerCase(java.util.Locale.ROOT).contains("brutto")) {
            return false;
        }
        return NETTO_MARK.matcher(html).find();
    }

    /** The project-specific material of an import. */
    private Imported createMaterial(ProjectEntity project, String link, Extracted fields, String photoKey) {
        String sellerHost = link == null ? null : host(link);
        String sellerName = firstText(fields.sellerName(), sellerHost);
        if (sellerName == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.materialAi.import.noSeller");
        }
        MaterialSellerEntity seller = reuseSeller(sellerName, fields.nip(), sellerHost);
        FinishingMaterialEntity material = new FinishingMaterialEntity();
        material.setProject(project);
        material.setSeller(seller);
        material.setCategory(first(MaterialCategoryEntity.class));
        material.setMaterial(first(MaterialEntity.class));
        material.setUnit(first(MeasurementUnitEntity.class));
        material.setType(matchMaterialType(fields.typeName()));
        material.setLink(link == null ? null : trim(link, 1024));
        if (fields.manufacturer() != null && !fields.manufacturer().isBlank()) {
            material.setProducer(reuseProducer(fields.manufacturer().strip()));
        }
        // FOR-11-00 Round 2 #1 / FOR-11-02 Round 8 #1: the shop price is the gross B. The purchase net NZ = B / 1.23
        // goes to purchasePrice, costNet and retailNet (all nets, R7.4); B itself is kept as retailGross.
        BigDecimal price = fields.price() == null ? BigDecimal.ZERO : fields.price();
        BigDecimal net = ShopPriceMath.netFromShopGross(price);
        material.setModel(trim(firstText(fields.model(), sellerName), 255));
        material.setPhoto(photoKey);
        material.setPurchasePrice(net);
        material.setCostNet(net);
        if (price.signum() > 0) {
            material.setRetailGross(ShopPriceMath.round2(price));
            material.setRetailNet(net);
        }
        material.setPackageVolume(BigDecimal.ONE);
        material.setActive(true);
        entityManager.persist(material);
        entityManager.flush();
        return new Imported(material.getId(), seller.getId(), seller.getNamePL(), material.getModel(),
                displayUrl(photoKey), price.signum() > 0 ? price : null);
    }

    private ProjectEntity project(Long projectId) {
        ProjectEntity project = projectId == null ? null : entityManager.find(ProjectEntity.class, projectId);
        if (project == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", projectId);
        }
        return project;
    }

    /** {@code 288.98 PLN} → 288.98; null for a missing or non-PLN price. */
    static BigDecimal amountOf(String tidy) {
        if (tidy == null) {
            return null;
        }
        Matcher m = Pattern.compile("^([0-9]+(?:\\.[0-9]+)?) (?i:PLN|zł|zl)$").matcher(tidy.trim());
        if (!m.matches()) {
            return null;
        }
        try {
            return new BigDecimal(m.group(1));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * What the model reads of a product page: its structured data (ld+json), its meta tags and its visible text,
     * without scripts and styles, at most 15 000 characters (the raw head is mostly scripts).
     */
    static String pageText(String html) {
        StringBuilder out = new StringBuilder();
        Matcher ld = Pattern.compile("<script[^>]+application/ld\\+json[^>]*>(.*?)</script>",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        while (ld.find() && out.length() < 6000) {
            out.append(ld.group(1).trim()).append('\n');
        }
        Matcher meta = Pattern.compile("<meta[^>]+>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (meta.find() && out.length() < 8000) {
            String tag = meta.group();
            if (tag.matches("(?is).*(og:|product:|itemprop|name=\"description\").*")) {
                out.append(tag).append('\n');
            }
        }
        String text = html.replaceAll("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>", " ")
                .replaceAll("(?s)<[^>]+>", " ").replaceAll("\\s+", " ");
        out.append(unescape(text));
        return out.length() > 15_000 ? out.substring(0, 15_000) : out.toString();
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

    /** The producer of the same name (PL or RU, case-insensitive), or a new one (R2 #16). */
    private com.foremen.dao.model.MaterialProducerEntity reuseProducer(String name) {
        String normalized = name.toLowerCase(Locale.ROOT);
        List<com.foremen.dao.model.MaterialProducerEntity> found = entityManager.createQuery(
                "select p from MaterialProducerEntity p where lower(p.namePL) = :name or lower(p.nameRU) = :name",
                com.foremen.dao.model.MaterialProducerEntity.class)
                .setParameter("name", normalized).setMaxResults(1).getResultList();
        if (!found.isEmpty()) {
            return found.get(0);
        }
        com.foremen.dao.model.MaterialProducerEntity producer = new com.foremen.dao.model.MaterialProducerEntity();
        producer.setCode("web-" + Integer.toUnsignedString(normalized.hashCode()));
        producer.setNamePL(trim(name, 255));
        producer.setNameRU(trim(name, 255));
        producer.setActive(true);
        entityManager.persist(producer);
        return producer;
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

    private record Answer(String text, List<String> pages, List<String> titles) {
        Answer(String text, List<String> pages) {
            this(text, pages, List.of());
        }
    }

    private record Opened(String finalUrl, String html, int status) {
        Opened(String finalUrl, String html) {
            this(finalUrl, html, html == null ? 0 : 200);
        }
    }

    private static final ThreadLocal<Boolean> retriedWithoutThinking = ThreadLocal.withInitial(() -> false);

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
                // R2 #16: collecting links needs no reasoning; thinking made one call take more than a minute.
                config.thinkingConfig(com.google.genai.types.ThinkingConfig.builder().thinkingBudget(0).build());
            }
            // A hanging call must not keep the background search RUNNING forever (R2 #15).
            config.httpOptions(com.google.genai.types.HttpOptions.builder().timeout(60_000).build());
            String fallback = llm.model() == null || llm.model().isBlank() ? "gemini-2.5-flash" : llm.model();
            GenerateContentResponse response = client.models.generateContent(
                    aiConfig.model(AiFeatureCode.MATERIAL_ANALOG, fallback),
                    prompt, config.build());
            List<String> pages = new ArrayList<>();
            List<String> titles = new ArrayList<>();
            sources(response, pages, titles);
            if (webSearch && pages.isEmpty()) {
                // R3: without thinking the model may answer from memory and invent shop urls; search again.
                throw new IllegalStateException("answer not grounded");
            }
            return new Answer(response.text() == null ? "[]" : response.text(), pages, titles);
        } catch (Exception ex) {
            log.debug("Analog search first call: {}", ex.toString());
            if (webSearch && !retriedWithoutThinking.get()) {
                // A model that rejects a zero thinking budget: one more try with its default thinking.
                retriedWithoutThinking.set(true);
                try {
                    GenerateContentResponse response = client.models.generateContent(
                            aiConfig.model(AiFeatureCode.MATERIAL_ANALOG,
                                    llm.model() == null || llm.model().isBlank() ? "gemini-2.5-flash" : llm.model()),
                            prompt, GenerateContentConfig.builder()
                                    .tools(List.of(Tool.builder().googleSearch(GoogleSearch.builder().build()).build()))
                                    .httpOptions(com.google.genai.types.HttpOptions.builder().timeout(90_000).build())
                                    .build());
                    List<String> pages = new ArrayList<>();
                    List<String> titles = new ArrayList<>();
                    sources(response, pages, titles);
                    return new Answer(response.text() == null ? "[]" : response.text(), pages, titles);
                } catch (Exception retry) {
                    log.warn("Analog search call failed: {}", retry.toString());
                } finally {
                    retriedWithoutThinking.remove();
                }
            }
            return new Answer("[]", List.of());
        }
    }

    /**
     * FOR-11-07b bug-report R6 #26: one call with a file the model reads as it is (a picture or a PDF);
     * {@code "{}"} when the model is not configured or the call fails.
     */
    private String askWithFile(String prompt, String mimeType, byte[] bytes) {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        if (llm == null || llm.stub() || (blank(llm.apiKey()) && blank(llm.project()))) {
            return "{}";
        }
        EstimateAiProperties.Credentials credentials = llm.credentials();
        Client client = GeminiClientFactory.build(llm.apiKey(), llm.project(), llm.location(),
                credentials == null ? null : credentials.path(),
                credentials == null ? null : credentials.location());
        try {
            String fallback = llm.model() == null || llm.model().isBlank() ? "gemini-2.5-flash" : llm.model();
            com.google.genai.types.Content content = com.google.genai.types.Content.fromParts(
                    com.google.genai.types.Part.fromText(prompt),
                    com.google.genai.types.Part.fromBytes(bytes, mimeType));
            GenerateContentResponse response = client.models.generateContent(
                    aiConfig.model(AiFeatureCode.MATERIAL_ANALOG, fallback), content,
                    GenerateContentConfig.builder()
                            .httpOptions(com.google.genai.types.HttpOptions.builder().timeout(90_000).build())
                            .build());
            return response.text() == null ? "{}" : response.text();
        } catch (Exception ex) {
            log.warn("File import call failed: {}", ex.toString());
            return "{}";
        }
    }

    private static void sources(GenerateContentResponse response, List<String> pages, List<String> titles) {
        if (response.candidates().isEmpty()) {
            return;
        }
        for (Candidate candidate : response.candidates().get()) {
            candidate.groundingMetadata().ifPresent(meta -> meta.groundingChunks().ifPresent(chunks -> {
                for (GroundingChunk chunk : chunks) {
                    chunk.web().ifPresent(web -> web.uri().ifPresent(uri -> {
                        if (!pages.contains(uri)) {
                            pages.add(uri);
                            titles.add(web.title().orElse(null));
                        }
                    }));
                }
            }));
        }
    }

    /** Follows redirects and keeps the page only when the final address answers. */
    private Opened open(String url) {
        Opened page = openPage(url, 120_000);
        return page == null || page.html() == null ? null : page;
    }

    /**
     * Follows redirects by hand (each hop re-checked as public) and returns the final address; {@code html} is
     * null when that page does not answer with 2xx. {@code null} when the redirects cannot be followed.
     */
    private Opened openPage(String url, int maxChars) {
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
                                .header("User-Agent", BROWSER).header("Accept", "text/html,application/xhtml+xml")
                                .header("Accept-Language", "pl-PL,pl;q=0.9").GET().build(),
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
                    return new Opened(current.toString(), null, status);
                }
                String html = response.body() == null ? "" : response.body();
                if (html.length() > maxChars) {
                    html = html.substring(0, maxChars);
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

    private static final String BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";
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
