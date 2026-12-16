package com.docutools.jocument.impl.excel.implementations;

import com.docutools.jocument.impl.excel.interfaces.ExcelWriter;
import java.util.HashMap;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;

/**
 * This is an implementation of the {@link ExcelWriter} interface.
 *
 * @author Anton Oellerer
 * @since 2024-08-21
 */
public class XSSFWriter implements ExcelWriter {
  private static final Logger logger = LogManager.getLogger();
  /**
   * The number of rows the first reservation of a loop allocates in advance, see {@link #shiftRows(int, int)}.
   */
  private static final int MIN_RESERVED_ROWS = 64;

  private final Workbook workbook;
  private final CreationHelper creationHelper;
  /**
   * Maps the {@link CellStyle} objects of the old workbook to the new ones.
   */
  private final Map<Integer, CellStyle> cellStyleMap = new HashMap<>();
  private final SortedSet<Integer> rowsToIgnore = new TreeSet<>();
  private Sheet currentSheet;
  private Row currentRow;
  private int leftMostColumn = -1;
  private int rightMostColumn = -1;
  private int rowsWritten = 0;
  private int sectionOffset = 0;
  /**
   * The number of rows the current outermost loop has inserted so far, which sizes the next reservation, see {@link #shiftRows(int, int)}.
   */
  private int insertedRows = 0;
  /**
   * The index of the first of the empty rows which have been allocated in advance for the rows the loop inserts.
   */
  private int reservedRowsStart = 0;
  /**
   * The number of empty rows starting at {@link #reservedRowsStart} which have been allocated in advance.
   */
  private int reservedRows = 0;

  /**
   * Creates a new SXSSFWriter.
   */
  public XSSFWriter(Workbook workbook) {
    this.creationHelper = workbook.getCreationHelper();
    this.workbook = workbook;
  }

  @Override
  public void newSheet(Sheet sheet) {
    currentSheet = sheet;
  }

  @Override
  public void newRow(Row row) {
    int rowNum = row.getRowNum() + sectionOffset + rowsWritten - rowsToIgnore.headSet(row.getRowNum()).size(); //row num is 0 based
    logger.debug("Creating new row {}", rowNum);
    if (reservedRows > 0 && rowNum == reservedRowsStart) {
      // a row written without shifting first (e.g. by a custom placeholder) takes up the next reserved row
      reservedRowsStart++;
      reservedRows--;
    }
    currentRow = currentSheet.createRow(rowNum);
    currentRow.setHeight(row.getHeight());
    if (row.isFormatted()) {
      currentRow.setRowStyle(cellStyleMap.computeIfAbsent((int) row.getRowStyle().getIndex(), i -> copyStyle(row.getRowStyle())));
    }
    currentRow.setZeroHeight(row.getZeroHeight());
    updateColumnStyles(row);
  }

  /**
   * Set the style of the columns accessed in this row.
   *
   * <p>Since apache POI does not have a global `leftMostColumn` and `rightMostColumn`, it is not possible to copy the default styles of each column
   * at the start of the report generation. Due to this, on each new row we check whether it accesses columns for which the default column style has
   * not been set yet, and copies the style to the new document.
   *
   * @param row The row to check for border column accesses
   */
  private void updateColumnStyles(Row row) {
    if (rightMostColumn == -1 || leftMostColumn == -1) {
      setup(row);
    }
    if (row.getLastCellNum() > rightMostColumn) {
      for (; rightMostColumn < row.getLastCellNum(); rightMostColumn++) {
        copyColumnStyle(rightMostColumn);
      }
      logger.debug("Rightmost column: {}", rightMostColumn);
    }
    if (row.getFirstCellNum() < leftMostColumn) {
      for (; leftMostColumn > row.getLastCellNum(); leftMostColumn--) {
        copyColumnStyle(leftMostColumn);
      }
      logger.debug("Leftmost column: {}", leftMostColumn);
    }
  }

  private void setup(Row row) {
    leftMostColumn = row.getFirstCellNum();
    rightMostColumn = row.getLastCellNum();
    logger.debug("Rightmost column: {}", rightMostColumn);
    logger.debug("Leftmost column: {}", leftMostColumn);
    for (int i = leftMostColumn; i < rightMostColumn; i++) {
      copyColumnStyle(i);
    }
  }

  private void copyColumnStyle(int rightMostColumn) {
    CellStyle columnStyle = currentSheet.getColumnStyle(rightMostColumn);
    if (columnStyle != null) {
      currentSheet.setDefaultColumnStyle(rightMostColumn,
          cellStyleMap.computeIfAbsent((int) columnStyle.getIndex(), i -> copyStyle(columnStyle)));
    }
  }

  @Override
  public void addCell(Cell cell) {
    logger.trace("Creating new cell {} {}", cell.getColumnIndex(), cell.getRow().getRowNum());
    var newCell = createNewCell(cell, 0);
    switch (cell.getCellType()) {
      case NUMERIC -> newCell.setCellValue(cell.getNumericCellValue());
      case STRING -> newCell.setCellValue(cell.getStringCellValue());
      case FORMULA -> newCell.setCellFormula(cell.getCellFormula());
      case BLANK -> newCell.setBlank();
      case BOOLEAN -> newCell.setCellValue(cell.getBooleanCellValue());
      case ERROR -> newCell.setCellErrorValue(cell.getErrorCellValue());
      default -> {
        // do nothing
      }
    }
    if (cell.getHyperlink() != null) {
      Hyperlink hyperlink = cell.getHyperlink();
      Hyperlink newHyperlink = creationHelper.createHyperlink(hyperlink.getType());
      newHyperlink.setAddress(hyperlink.getAddress());
      newHyperlink.setLabel(hyperlink.getLabel());
      newCell.setHyperlink(newHyperlink);
    }
  }

  @Override
  public void addCell(Cell templateCell, String newCellText) {
    addCell(templateCell, newCellText, 0);
  }

  @Override
  public void addCell(Cell templateCell, double newCellValue) {
    addCell(templateCell, newCellValue, 0);
  }

  @Override
  public void addCell(Cell templateCell, String newCellText, int columnOffset) {
    logger.trace("Creating new cell {} {} with text {}",
        templateCell.getColumnIndex() + columnOffset, templateCell.getRow().getRowNum(), newCellText);
    var newCell = createNewCell(templateCell, columnOffset);
    if (templateCell.getCellType() == CellType.FORMULA) {
      newCell.setCellFormula(newCellText);
    } else {
      newCell.setCellValue(newCellText);
    }
  }

  @Override
  public void addCell(Cell templateCell, double newCellValue, int columnOffset) {
    logger.trace("Creating new cell {} {} with double value {} and offset {}",
        templateCell.getColumnIndex(), templateCell.getRow().getRowNum(), newCellValue, columnOffset);
    var newCell = createNewCell(templateCell, columnOffset);
    newCell.setCellValue(newCellValue);
  }

  private Cell createNewCell(Cell templateCell, int columnOffset) {
    var newCell = currentRow.createCell(templateCell.getColumnIndex() + columnOffset, templateCell.getCellType());
    newCell.setCellComment(templateCell.getCellComment());
    newCell.setCellStyle(cellStyleMap.computeIfAbsent((int) templateCell.getCellStyle().getIndex(), i -> copyStyle(templateCell.getCellStyle())));
    newCell.setHyperlink(templateCell.getHyperlink());
    currentSheet.setColumnWidth(templateCell.getColumnIndex(), templateCell.getSheet().getColumnWidth(templateCell.getColumnIndex()));
    return newCell;
  }

  @Override
  public void setRow(Row row) {
    this.currentRow = row;
  }

  @Override
  public void deleteRows(int loopStart, int noRows) {
    for (int i = loopStart; i < loopStart + noRows; i++) {
      Row row = currentSheet.getRow(i);
      if (row != null) {
        currentSheet.removeRow(row);
      }
    }
    if (loopStart + noRows <= currentSheet.getLastRowNum()) {
      currentSheet.shiftRows(loopStart + noRows, currentSheet.getLastRowNum(), -noRows);
    }
  }

  /**
   * Make room for {@code toShift} new rows at the insertion point of the template row {@code startingRow} by shifting the rows below it down.
   *
   * <p>Every call to {@link Sheet#shiftRows(int, int, int)} costs time proportional to the number of rows in the sheet, no matter how many rows
   * move. Shifting once per inserted row thus takes quadratic time when there are rows below the loop. Because of this, the rows below are moved
   * down further than needed, and the following insertions use up these reserved rows. Whenever they run out, as many rows as the loop has inserted
   * so far are reserved again, so the rows below a loop are only shifted a logarithmic number of times. If a row is inserted anywhere else, the
   * reserved rows are released and the reservation starts over at that row. Unused reserved rows are released when the loop has been processed,
   * which gives the same layout as if every row had been shifted on its own.
   *
   * @param startingRow The template row whose copy is inserted
   * @param toShift     The number of rows to make room for
   */
  @Override
  public void shiftRows(int startingRow, int toShift) {
    //rows are 1 indexed, row nums 0
    int insertionPoint = startingRow + sectionOffset + rowsWritten - rowsToIgnore.headSet(startingRow).size();
    if (reservedRows > 0) {
      if (insertionPoint == reservedRowsStart && toShift <= reservedRows) {
        reservedRowsStart += toShift;
        reservedRows -= toShift;
        insertedRows += toShift;
        return;
      }
      logger.debug("Row inserted at {} instead of {}, releasing the reserved rows", insertionPoint, reservedRowsStart);
      releaseReservedRows();
    }
    int lastRowNum = currentSheet.getLastRowNum();
    if (insertionPoint <= lastRowNum) {
      int rowsToReserve = Math.max(MIN_RESERVED_ROWS, insertedRows);
      // POI throws if a row would be moved past the last row of the sheet (1,048,576 in .xlsx), so reserve at most the rows left below the last
      // row. If not even the rows to insert now fit, the rows below the loop cannot be kept, so fail with a message saying so.
      int maxShift = workbook.getSpreadsheetVersion().getLastRowIndex() - lastRowNum;
      if (toShift > maxShift) {
        throw new IllegalStateException("Cannot insert %d row(s) at row %d: the rows below would be moved past the last row of the sheet (%d)"
            .formatted(toShift, insertionPoint + 1, workbook.getSpreadsheetVersion().getMaxRows()));
      }
      int shift = Math.min(toShift + rowsToReserve, maxShift);
      logger.debug("Shifting rows {} to {} down by {}", insertionPoint, lastRowNum, shift);
      currentSheet.shiftRows(insertionPoint, lastRowNum, shift);
      reservedRowsStart = insertionPoint + toShift;
      reservedRows = shift - toShift;
    }
    insertedRows += toShift;
  }

  /**
   * Shift the rows below the reserved rows back up, so no empty rows are left where the expected rows have not been inserted.
   */
  private void releaseReservedRows() {
    if (reservedRows > 0) {
      int firstRowBelow = reservedRowsStart + reservedRows;
      int lastRowNum = currentSheet.getLastRowNum();
      if (firstRowBelow <= lastRowNum) {
        logger.debug("Releasing {} unused reserved rows at {}", reservedRows, reservedRowsStart);
        currentSheet.shiftRows(firstRowBelow, lastRowNum, -reservedRows);
      }
      reservedRows = 0;
    }
  }

  @Override
  public void updateRowsWritten(int rows) {
    this.rowsWritten += rows;
  }

  @Override
  public void addRowToIgnore(int row) {
    this.rowsToIgnore.add(row);
  }

  @Override
  public void setSectionOffset(int rows) {
    this.sectionOffset = rows;
  }

  @Override
  public void finishLoopProcessing(int rowNum, int loopSize) {
    releaseReservedRows();
    this.insertedRows = 0;
    this.deleteRows(rowNum, loopSize);
    this.sectionOffset = 0;
    this.rowsWritten = 0;
    rowsToIgnore.clear();
  }

  private CellStyle copyStyle(CellStyle cellStyle) {
    var newStyle = workbook.createCellStyle();
    newStyle.cloneStyleFrom(cellStyle);
    // https://bz.apache.org/bugzilla/show_bug.cgi?id=69629
    setDefaultColorToBlack(cellStyle);
    return newStyle;
  }

  /**
   * Workaround for <a href="https://bz.apache.org/bugzilla/show_bug.cgi?id=69629">Apache POI bug #69629</a> where in some cases the explicit style is not detected.
   * In this case, the font color is set to lilac, which is seldom in line with spreadsheet designs, thus it is set to black here.
   *
   * @param cellStyle The cell style of the
   */
  private void setDefaultColorToBlack(CellStyle cellStyle) {
    if (cellStyle instanceof XSSFCellStyle xssfCellStyle) {
      XSSFFont font = xssfCellStyle.getFont();
      XSSFColor xssfColor = font.getXSSFColor();
      if (xssfColor != null && xssfColor.isRGB()) {
        byte[] argb = xssfColor.getARGB();
        if (isStandardLilac(argb)) {
          font.setColor(new XSSFColor(new byte[] {(byte) 255, (byte) 0, (byte) 0, (byte) 0}));
        }
      }
    }
  }

  private boolean isStandardLilac(byte[] getColorArray) {
    if (getColorArray == null) {
      return false;
    } else if (getColorArray.length == 4) {
      return getColorArray[0] == -1 && getColorArray[1] == -88 && getColorArray[2] == -113 && getColorArray[3] == -86;
    }
    return false;
  }
}