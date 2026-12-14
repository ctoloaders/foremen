package com.foremen.service.gdriveimport.ai;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * FOR-05-04b (design B5) - turns the sheets of a group into compact text for the AI re-parse:
 * one line per non-empty row, {@code R<row>: C<col>=<value> | ...}, hyperlink targets appended as
 * {@code <value> <url>}. The text is limited by {@code max-ai-dump-chars}: the header rows (the
 * first {@value #HEADER_ROWS} non-empty rows of each sheet) are always kept, the remaining rows
 * are added in order while they fit, and a closing line says how many rows were cut.
 */
public final class SheetDumper {

    /** Non-empty rows at the top of a sheet that are never cut. */
    public static final int HEADER_ROWS = 8;
    /** Cap of one cell text; a longer text is cut so a single cell cannot eat the budget. */
    static final int MAX_CELL_CHARS = 300;
    /** Cap of one line of a header row. */
    static final int MAX_HEADER_LINE_CHARS = 2000;

    private static final String WORKERS_LIST = "Lista pracowników";
    /** Normalized names of the sheets of the other groups; the remaining sheets are worker sheets. */
    private static final Set<String> KNOWN_NON_WORKER = Set.of("wymiary", "suma", "oferta", "dodatkowe",
            "harmonogram prac", "harmonogram dostaw", "rozliczenie", "mat. budowlane",
            "mat. wykonczeniowe", "lista pracownikow");

    private SheetDumper() {
    }

    /** Sheet names (as the scripts open them) that belong to the group; workers: the list plus worker sheets. */
    static List<String> sheetNamesOf(ParseGroup group) {
        return switch (group) {
            case WYMIARY -> List.of("Wymiary");
            case SUMA -> List.of("Suma");
            case OFERTA -> List.of("Oferta");
            case DODATKOWE -> List.of("Dodatkowe");
            case HARMONOGRAM_PRAC -> List.of("Harmonogram prac");
            case MATERIALS -> List.of("Mat. budowlane", "Mat. wykończeniowe");
            case ROZLICZENIE -> List.of("Rozliczenie");
            case DOSTAW -> List.of("Harmonogram dostaw");
            case WORKERS -> List.of(WORKERS_LIST);
        };
    }

    /** Dump of the sheets of {@code group}; the budget is shared by the sheets evenly. */
    public static String dump(Path workbookPath, ParseGroup group, int maxChars) {
        try (InputStream in = Files.newInputStream(workbookPath); Workbook wb = WorkbookFactory.create(in)) {
            List<Sheet> sheets = new ArrayList<>();
            for (String name : sheetNamesOf(group)) {
                Sheet s = find(wb, name);
                if (s != null) {
                    sheets.add(s);
                }
            }
            if (group == ParseGroup.WORKERS) {
                for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                    Sheet s = wb.getSheetAt(i);
                    if (!KNOWN_NON_WORKER.contains(norm(s.getSheetName())) && !sheets.contains(s)) {
                        sheets.add(s);
                    }
                }
            }
            if (sheets.isEmpty()) {
                return "";
            }
            int each = Math.max(200, maxChars / sheets.size());
            StringBuilder out = new StringBuilder();
            for (Sheet s : sheets) {
                out.append(dumpSheet(s, each));
            }
            return out.toString();
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Cannot dump workbook for " + group + ": " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * Dump of one sheet: a {@code ### Sheet: name} line, then the rows. Header rows are always kept;
     * other rows only while the text stays within {@code maxChars}.
     */
    public static String dumpSheet(Sheet sheet, int maxChars) {
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        StringBuilder out = new StringBuilder("### Sheet: ").append(sheet.getSheetName()).append('\n');
        int nonEmpty = 0;
        int cut = 0;
        boolean full = false;
        for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            String line = line(row, r, formatter);
            if (line == null) {
                continue;
            }
            nonEmpty++;
            if (nonEmpty <= HEADER_ROWS) {
                out.append(cap(line, MAX_HEADER_LINE_CHARS)).append('\n');
                continue;
            }
            if (!full && out.length() + line.length() + 1 <= maxChars) {
                out.append(line).append('\n');
            } else {
                full = true;
                cut++;
            }
        }
        if (cut > 0) {
            out.append("... ").append(cut).append(" more rows cut (size limit)\n");
        }
        return out.toString();
    }

    private static String line(Row row, int index, DataFormatter formatter) {
        if (row == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Cell cell : row) {
            String value = text(cell, formatter);
            Hyperlink link = cell.getHyperlink();
            String url = link == null ? null : link.getAddress();
            if (value.isEmpty() && (url == null || url.isBlank())) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append('C').append(cell.getColumnIndex() + 1).append('=').append(cap(value, MAX_CELL_CHARS));
            if (url != null && !url.isBlank() && !value.contains(url)) {
                sb.append(' ').append(cap(url, MAX_CELL_CHARS));
            }
        }
        if (sb.length() == 0) {
            return null;
        }
        return "R" + (index + 1) + ": " + sb;
    }

    private static String text(Cell cell, DataFormatter formatter) {
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        String value;
        switch (type) {
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDate d = cell.getLocalDateTimeCellValue().toLocalDate();
                    value = d.toString();
                } else {
                    value = java.math.BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                }
            }
            case BOOLEAN -> value = Boolean.toString(cell.getBooleanCellValue());
            case ERROR -> value = formatter.formatCellValue(cell);
            case STRING -> value = cell.getStringCellValue();
            default -> value = "";
        }
        return value.replace('\n', ' ').replace('\r', ' ').strip();
    }

    private static String cap(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static Sheet find(Workbook wb, String name) {
        String wanted = norm(name);
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            if (norm(wb.getSheetName(i)).equals(wanted)) {
                return wb.getSheetAt(i);
            }
        }
        return null;
    }

    private static String norm(String s) {
        String d = Normalizer.normalize(s == null ? "" : s.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return d.replaceAll("\\p{M}+", "").replace('ł', 'l');
    }
}
