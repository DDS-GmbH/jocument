package com.docutools.jocument.impl.excel.implementations;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Tests the row reservation of {@link XSSFWriter}, driving it the way {@link ExcelGenerator} does for a loop with one body row.
 * However the rows below the loop are reserved, the rows have to end up where shifting once per inserted row puts them.
 */
@DisplayName("XSSF Writer Tests")
@Tag("automated")
@Tag("xssf")
class XSSFWriterTest {
  private static final int LOOP_START = 0;
  private static final int LOOP_BODY = 1;
  private static final int LOOP_SIZE = 3;

  private XSSFWorkbook workbook;
  private Sheet sheet;
  private XSSFWriter writer;

  @BeforeEach
  void setUp() {
    workbook = new XSSFWorkbook();
    sheet = workbook.createSheet();
    sheet.createRow(0).createCell(0).setCellValue("{{items}}");
    sheet.createRow(1).createCell(0).setCellValue("{{name}}");
    sheet.createRow(2).createCell(0).setCellValue("{{/items}}");
    sheet.createRow(3).createCell(0).setCellValue("Footer 1");
    sheet.createRow(4).createCell(0).setCellValue("Footer 2");
    writer = new XSSFWriter(workbook);
    writer.newSheet(sheet);
    writer.addRowToIgnore(LOOP_START);
    writer.addRowToIgnore(LOOP_START + LOOP_SIZE - 1);
    writer.setSectionOffset(LOOP_SIZE);
  }

  @AfterEach
  void tearDown() throws IOException {
    workbook.close();
  }

  @Test
  @DisplayName("Should insert the rows above the rows below the loop without leaving unused reserved rows.")
  void shouldInsertRowsAboveRowsBelowLoop() {
    insertRow("Item 1");
    insertRow("Item 2");
    insertRow("Item 3");
    writer.finishLoopProcessing(LOOP_START, LOOP_SIZE);

    assertRows("Item 1", "Item 2", "Item 3", "Footer 1", "Footer 2");
  }

  @Test
  @DisplayName("Should reserve more rows whenever the reserved rows run out.")
  void shouldReserveMoreRowsWhenTheyRunOut() {
    String[] items = IntStream.rangeClosed(1, 1_000).mapToObj(i -> "Item " + i).toArray(String[]::new);

    for (String item : items) {
      insertRow(item);
    }
    writer.finishLoopProcessing(LOOP_START, LOOP_SIZE);

    assertRows(Stream.concat(Stream.of(items), Stream.of("Footer 1", "Footer 2")).toArray(String[]::new));
  }

  @Test
  @DisplayName("Should give the same layout as shifting row by row when a row is inserted after a gap.")
  void shouldKeepRowByRowLayoutAfterGap() {
    insertRow("Item 1");
    writer.updateRowsWritten(1); // the next row is inserted one row further down
    insertRow("Item 2");
    writer.finishLoopProcessing(LOOP_START, LOOP_SIZE);

    // shifting row by row moves only the rows from the insertion point on, so "Footer 1" stays in the gap
    assertRows("Item 1", "Footer 1", "Item 2", "Footer 2");
  }

  @Test
  @DisplayName("Should use up reserved rows which are written without shifting first.")
  void shouldUseReservedRowsWrittenWithoutShifting() {
    insertRow("Item 1");
    // like a custom placeholder writing an additional row
    writer.newRow(sheet.getRow(LOOP_BODY));
    writer.addCell(sheet.getRow(LOOP_BODY).getCell(0), "Item 1, continued");
    writer.updateRowsWritten(1);
    insertRow("Item 2");
    writer.finishLoopProcessing(LOOP_START, LOOP_SIZE);

    assertRows("Item 1", "Item 1, continued", "Item 2", "Footer 1", "Footer 2");
  }

  @Test
  @DisplayName("Should fail with a clear message when the rows below the loop would be moved past the last row of the sheet.")
  void shouldFailWhenRowsBelowDoNotFit() {
    sheet.createRow(workbook.getSpreadsheetVersion().getLastRowIndex()).createCell(0).setCellValue("Last row");

    var exception = assertThrows(IllegalStateException.class, () -> writer.shiftRows(LOOP_BODY, 1));

    assertThat(exception.getMessage(), containsString("past the last row of the sheet (1048576)"));
  }

  private void insertRow(String text) {
    Row templateRow = sheet.getRow(LOOP_BODY);
    writer.shiftRows(LOOP_BODY, 1);
    writer.newRow(templateRow);
    writer.addRowToIgnore(LOOP_BODY);
    writer.updateRowsWritten(1);
    writer.addCell(templateRow.getCell(0), text);
  }

  private void assertRows(String... texts) {
    assertThat(sheet.getLastRowNum(), equalTo(texts.length - 1));
    for (int i = 0; i < texts.length; i++) {
      assertThat("row " + i, sheet.getRow(i).getCell(0).getStringCellValue(), equalTo(texts[i]));
    }
  }
}
