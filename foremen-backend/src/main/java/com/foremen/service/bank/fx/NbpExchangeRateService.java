package com.foremen.service.bank.fx;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.exception.ForemenApiException;

import lombok.extern.slf4j.Slf4j;

/**
 * Mid rates of NBP table A (PLN per one unit of a foreign currency) for an approximate match of a
 * bank line against documents in another currency. The rate is the table published on the requested
 * date, or the nearest earlier table within {@link #LOOKBACK_DAYS} when that day has none (weekend,
 * holiday). PLN is the cross and is not listed. Nothing is stored.
 */
@Slf4j
@Service
public class NbpExchangeRateService {

    static final String UNAVAILABLE = "error.bank.fx.unavailable";
    static final int LOOKBACK_DAYS = 10;
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final String TABLE_URL = "https://api.nbp.pl/api/exchangerates/tables/a/%s/?format=json";

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final TableFetcher fetcher;
    private final ConcurrentHashMap<LocalDate, FxTable> cache = new ConcurrentHashMap<>();

    public NbpExchangeRateService() {
        this(NbpExchangeRateService::fetchTable);
    }

    NbpExchangeRateService(TableFetcher fetcher) {
        this.fetcher = fetcher;
    }

    /** PLN per 1 unit of each published currency. {@code requestedDate} is the date asked for. */
    public record FxTable(LocalDate requestedDate, LocalDate effectiveDate, Map<String, BigDecimal> plnPerUnit) {
    }

    /** {@code null} when that day has no table (HTTP 404). */
    @FunctionalInterface
    interface TableFetcher {
        String fetch(LocalDate date) throws IOException, InterruptedException;
    }

    public FxTable rates(LocalDate date) {
        if (date == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.invalid.field.name", "date");
        }
        LocalDate today = LocalDate.now(WARSAW);
        LocalDate asked = date.isAfter(today) ? today : date;
        FxTable cached = cache.get(asked);
        if (cached != null) {
            return cached;
        }
        try {
            for (int back = 0; back <= LOOKBACK_DAYS; back++) {
                LocalDate day = asked.minusDays(back);
                String body = fetcher.fetch(day);
                FxTable parsed = body == null ? null : parse(asked, body);
                if (parsed == null) {
                    continue;
                }
                cache.put(asked, parsed);
                return parsed;
            }
        } catch (IOException e) {
            log.warn("NBP table A lookup failed: {}", e.toString());
            throw new ForemenApiException(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("NBP table A lookup interrupted");
            throw new ForemenApiException(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
        }
        throw new ForemenApiException(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
    }

    private static FxTable parse(LocalDate requested, String body) {
        try {
            JsonNode root = JSON.readTree(body);
            JsonNode table = root.isArray() && !root.isEmpty() ? root.get(0) : root;
            if (table == null || !table.hasNonNull("effectiveDate")) {
                return null;
            }
            JsonNode rates = table.get("rates");
            if (rates == null || !rates.isArray() || rates.isEmpty()) {
                return null;
            }
            Map<String, BigDecimal> perUnit = new LinkedHashMap<>();
            for (JsonNode rate : rates) {
                String code = rate.path("code").asText("").trim().toUpperCase();
                JsonNode mid = rate.get("mid");
                if (code.length() != 3 || mid == null || !mid.isNumber()) {
                    continue;
                }
                BigDecimal value = mid.decimalValue();
                if (value.signum() > 0) {
                    perUnit.put(code, value);
                }
            }
            if (perUnit.isEmpty()) {
                return null;
            }
            return new FxTable(requested, LocalDate.parse(table.get("effectiveDate").asText()), Map.copyOf(perUnit));
        } catch (IOException | RuntimeException e) {
            log.warn("NBP table A payload could not be read");
            return null;
        }
    }

    private static String fetchTable(LocalDate date) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(TABLE_URL.formatted(date)))
                .timeout(Duration.ofSeconds(8))
                .header("Accept", "application/json")
                .header("User-Agent", "Foremen")
                .GET()
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status == 404) {
            return null;
        }
        if (status >= 200 && status < 300) {
            return response.body();
        }
        throw new IOException("NBP HTTP " + status);
    }
}
