package com.foremen.service.bank.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.foremen.exception.ForemenApiException;

class NbpExchangeRateServiceTest {

    private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 20);

    @Test
    @DisplayName("a day without a table uses the nearest earlier NBP table")
    void walksBackToThePublishedTable() {
        NbpExchangeRateService service = new NbpExchangeRateService(day -> {
            if (!day.equals(FRIDAY)) {
                return null;
            }
            return table(FRIDAY, "USD", "4.0000", "EUR", "4.3000");
        });

        NbpExchangeRateService.FxTable rates = service.rates(FRIDAY.plusDays(2));

        assertThat(rates.requestedDate()).isEqualTo(FRIDAY.plusDays(2));
        assertThat(rates.effectiveDate()).isEqualTo(FRIDAY);
        assertThat(rates.plnPerUnit().get("USD")).isEqualByComparingTo("4.0000");
        assertThat(rates.plnPerUnit().get("EUR")).isEqualByComparingTo("4.3000");
        assertThat(rates.plnPerUnit()).doesNotContainKey("PLN");
    }

    @Test
    @DisplayName("the table for a date is fetched once")
    void cachesTheResolvedTable() {
        AtomicInteger calls = new AtomicInteger();
        NbpExchangeRateService service = new NbpExchangeRateService(day -> {
            calls.incrementAndGet();
            return table(day, "USD", "3.6500");
        });

        service.rates(FRIDAY);
        service.rates(FRIDAY);

        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("no table within the lookback is unavailable")
    void noTableIsUnavailable() {
        NbpExchangeRateService service = new NbpExchangeRateService(day -> null);

        assertThatThrownBy(() -> service.rates(FRIDAY))
                .isInstanceOf(ForemenApiException.class)
                .extracting(e -> ((ForemenApiException) e).getStatus())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private static String table(LocalDate date, String... codeThenMid) {
        StringBuilder rates = new StringBuilder();
        for (int i = 0; i < codeThenMid.length; i += 2) {
            if (i > 0) {
                rates.append(',');
            }
            rates.append("{\"code\":\"").append(codeThenMid[i]).append("\",\"mid\":").append(codeThenMid[i + 1]).append('}');
        }
        return "[{\"table\":\"A\",\"effectiveDate\":\"" + date + "\",\"rates\":[" + rates + "]}]";
    }
}
