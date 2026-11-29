package com.foremen.service.signing.merge;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

/**
 * Formats merge values with the document's {@code templateLocale}, never the caller's UI locale.
 * {@code RU} uses Russian; every other document language ({@code PL}, {@code BILINGUAL}, unset)
 * uses Polish.
 */
public final class MergeFormats {

    private MergeFormats() {
    }

    public static Locale locale(String templateLocale) {
        if (templateLocale != null && templateLocale.equalsIgnoreCase("RU")) {
            return Locale.forLanguageTag("ru-RU");
        }
        return Locale.forLanguageTag("pl-PL");
    }

    public static String date(LocalDate date, String templateLocale) {
        if (date == null) {
            return null;
        }
        return DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
                .withLocale(locale(templateLocale))
                .format(date);
    }

    public static String date(LocalDateTime dateTime, String templateLocale) {
        return dateTime == null ? null : date(dateTime.toLocalDate(), templateLocale);
    }

    public static String money(BigDecimal value, String templateLocale) {
        if (value == null) {
            return null;
        }
        DecimalFormat format = new DecimalFormat(
                "#,##0.00", DecimalFormatSymbols.getInstance(locale(templateLocale)));
        return format.format(value.setScale(2, RoundingMode.HALF_UP));
    }

    public static String quantity(BigDecimal value, String templateLocale) {
        if (value == null) {
            return "";
        }
        DecimalFormat format = new DecimalFormat(
                "#,##0.##", DecimalFormatSymbols.getInstance(locale(templateLocale)));
        return format.format(value);
    }
}
