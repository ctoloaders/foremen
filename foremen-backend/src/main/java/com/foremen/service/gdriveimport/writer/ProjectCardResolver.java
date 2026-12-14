package com.foremen.service.gdriveimport.writer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FOR-05-04b (Requirement 5.1) - the pure rules that choose the project name and address of an imported
 * project. Name order: the name the user entered, the workbook's {@code Inwestycja}, the file name without
 * the extension. Address order: the address the user entered, the part of the file name that looks like a
 * street address with a postal code, otherwise empty.
 */
public final class ProjectCardResolver {

    /** A Polish postal code followed by the city word: {@code 02-495 Warszawa}. */
    private static final Pattern POSTAL_CITY = Pattern.compile("\\b\\d{2}-\\d{3}\\s+\\p{L}[\\p{L}-]*");
    private static final Pattern POSTAL = Pattern.compile("\\b\\d{2}-\\d{3}\\b");

    private ProjectCardResolver() {
    }

    /**
     * Name of the project.
     *
     * @param entered       the name typed by the user, or {@code null}/blank
     * @param workbookName  {@code Inwestycja} of {@code Suma} / {@code Harmonogram prac}, or {@code null}
     * @param fileStem      the workbook file name without the extension
     */
    public static String resolveName(String entered, String workbookName, String fileStem) {
        for (String candidate : new String[] {entered, workbookName, fileStem}) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
    }

    /**
     * Address looked for in the file name: the street segment (the comma-separated part before the postal
     * code that holds a house number) plus {@code <postal> <city>}. Returns {@code null} when the file name
     * has no postal code or no street segment.
     */
    public static String addressFromFileName(String fileStem) {
        if (fileStem == null || fileStem.isBlank()) {
            return null;
        }
        String[] parts = fileStem.split(",");
        for (int i = 1; i < parts.length; i++) {
            if (!POSTAL.matcher(parts[i]).find()) {
                continue;
            }
            Matcher city = POSTAL_CITY.matcher(parts[i]);
            if (!city.find()) {
                return null;
            }
            String street = parts[i - 1].replaceAll("^[\\s_]+", "").trim();
            if (street.isEmpty() || !street.matches(".*\\p{L}.*") || !street.matches(".*\\d.*")) {
                return null;
            }
            return street + ", " + city.group().trim();
        }
        return null;
    }

    /**
     * {@code true} when the project name stored at start was a fallback (the file name stem or the literal
     * {@code Import}), so a workbook {@code Inwestycja} may replace it.
     */
    public static boolean isFallbackName(String currentName, String fileStem) {
        if (currentName == null || currentName.isBlank()) {
            return true;
        }
        String n = currentName.trim();
        return "Import".equals(n) || (fileStem != null && n.equals(fileStem.trim()));
    }
}
