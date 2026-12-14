package com.foremen.service.gdriveimport.ai;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** FOR-05-04b task 3.6 (Requirement 4.4) - the sheet dump keeps header rows under the size limit. */
class SheetDumperTest {

    @TempDir
    Path tmp;

    private static Sheet bigSheet(XSSFWorkbook wb, String name, int dataRows) {
        Sheet sheet = wb.createSheet(name);
        for (int r = 0; r < 8; r++) {
            Row row = sheet.createRow(r);
            row.createCell(0).setCellValue("HEADER-" + (r + 1));
            row.createCell(1).setCellValue(r + 1);
        }
        for (int r = 8; r < 8 + dataRows; r++) {
            Row row = sheet.createRow(r);
            row.createCell(0).setCellValue("data row number " + r + " with some padding text");
            row.createCell(2).setCellValue(r * 1.5);
        }
        return sheet;
    }

    @Test
    void sizeLimitCutsDataRowsButKeepsHeaderRows() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = bigSheet(wb, "Oferta", 500);
            String dump = SheetDumper.dumpSheet(sheet, 1200);

            for (int i = 1; i <= 8; i++) {
                assertThat(dump).contains("R" + i + ": C1=HEADER-" + i + " | C2=" + i);
            }
            assertThat(dump).contains("more rows cut");
            assertThat(dump).doesNotContain("R500:");
            assertThat(dump.length()).isLessThan(1200 + 200);
        }
    }

    @Test
    void headerRowsStayEvenWhenLimitIsSmallerThanHeader() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            String dump = SheetDumper.dumpSheet(bigSheet(wb, "Oferta", 50), 10);
            assertThat(dump).contains("HEADER-1").contains("HEADER-8").doesNotContain("R9:");
        }
    }

    @Test
    void smallSheetIsDumpedWholeWithHyperlinkTarget() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("Mat. budowlane");
            Row row = sheet.createRow(2);
            row.createCell(0).setCellValue("invoice");
            CreationHelper helper = wb.getCreationHelper();
            Hyperlink link = helper.createHyperlink(HyperlinkType.URL);
            link.setAddress("https://drive.google.com/file/d/abc/view");
            row.getCell(0).setHyperlink(link);
            row.createCell(3).setCellValue(12.50);

            String dump = SheetDumper.dumpSheet(sheet, 10_000);

            assertThat(dump).contains("### Sheet: Mat. budowlane")
                    .contains("R3: C1=invoice https://drive.google.com/file/d/abc/view | C4=12.5")
                    .doesNotContain("more rows cut");
        }
    }

    @Test
    void groupDumpPicksTheSheetsOfTheGroup() throws Exception {
        Path file = tmp.resolve("book.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(file)) {
            bigSheet(wb, "Wymiary", 2);
            bigSheet(wb, "Suma", 2);
            wb.write(out);
        }

        String dump = SheetDumper.dump(file, ParseGroup.WYMIARY, 5000);

        assertThat(dump).contains("### Sheet: Wymiary").doesNotContain("### Sheet: Suma");
        assertThat(SheetDumper.dump(file, ParseGroup.DOSTAW, 5000)).isEmpty();
    }
}
