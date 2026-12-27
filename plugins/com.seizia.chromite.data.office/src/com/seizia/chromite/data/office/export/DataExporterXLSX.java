/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 * Modifications Copyright (C) 2026 Chromite contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.seizia.chromite.data.office.export;

import org.apache.poi.hssf.usermodel.HSSFFormulaEvaluator;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.*;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.data.*;
import com.seizia.chromite.model.exec.DBCResultSet;
import com.seizia.chromite.model.exec.DBCSession;
import com.seizia.chromite.model.exec.DBExecUtils;
import com.seizia.chromite.model.runtime.DBRProgressMonitor;
import com.seizia.chromite.model.struct.DBSEntity;
import com.seizia.chromite.runtime.DBWorkbench;
import com.seizia.chromite.tools.transfer.DTUtils;
import com.seizia.chromite.tools.transfer.internal.DTMessages;
import com.seizia.chromite.tools.transfer.stream.IAppendableDataExporter;
import com.seizia.chromite.tools.transfer.stream.IStreamDataExporterSite;
import com.seizia.chromite.tools.transfer.stream.StreamTransferConsumer;
import com.seizia.chromite.tools.transfer.stream.exporter.StreamExporterAbstract;
import com.seizia.chromite.utils.ContentUtils;
import com.seizia.chromite.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.awt.*;
import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Export XLSX with Apache POI
 *
 * 설계:
 * <ul>
 *     <li>엑셀 칸 하나는 32,767자(UTF-16 단위)까지다. POI는 더 긴 글을 거절하므로 그보다 긴 글은 잘라 쓴다. 자를 때 두 반쪽 문자를
 *     가르지 않는다({@link GeneralUtils#truncateText}): 남은 반쪽은 파일의 UTF-8에서 {@code ?}가 된다. 데이터 칸만이 아니라 이 클래스가
 *     쓰는 모든 글 칸(머리글의 열 이름·설명, SQL 시트, 사용자가 정한 NULL·참·거짓 글, 1900년 전 날짜 글)이 같은 한도를 거친다. 한도를 거치지
 *     않은 칸 하나가 내보내기를 실패시키거나(머리글) SQL 시트를 말없이 비웠기 때문이다.</li>
 *     <li>자른 칸은 말없이 넘기지 않는다. 데이터 칸(수와 첫 칸의 데이터 행 번호·열 이름), 머리글 칸, SQL 시트 칸을 종류별로 세어 두었다가 행을
 *     다 쓴 뒤({@link #exportFooter}) 한 번 경고 알림으로 알린다({@code DBPPlatformUI.showWarningNotification}, 넣기 롤백 알림과 같은 길).
 *     그래서 내보내기 마법사, 저장된 작업, 결과 표의 Excel 내보내기·Excel에서 열기가 모두 같은 알림을 낸다. 실패·취소한 내보내기는 footer를
 *     쓰지 않으므로 알리지 않는다. SQL 시트는 알림 뒤({@link #dispose})에 쓰므로 footer에서 같은 글({@link #getSqlSheetTexts})로 미리 센다.
 *     알림은 로그에도 한 줄로 남으므로 칸마다 쓰던 로그는 두지 않는다.</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-21 Chromite: 32,767자를 넘는 칸을 두 반쪽 문자 사이에서 자르지 않고, 자른 칸 수와 첫 칸을 알림으로 알림(결함 659,
 *   docs/chromite/swing-data-transfer.md "엑셀 칸 한도")
 * - 2026-12-21 Chromite: 머리글 칸, SQL 시트 칸, 사용자가 정한 글의 칸도 같은 한도로 자르고 알림에 종류별로 셈. 전에는 긴 열 설명·이름이
 *   내보내기를 실패시켰고 긴 SQL은 SQL 시트를 말없이 비웠다. 알림의 첫 칸 열 이름은 100자로 줄여 긴 이름이 알림을 키우지 않게 함(결함 663,
 *   docs/chromite/swing-data-transfer.md "엑셀 칸 한도")
 * - 2026-12-27 Chromite: SQL 시트를 쓰다 난 오류를 로그로만 남기지 않고 내보내기의 오류로 냄. 통합 문서를 쓰지 못해도 POI의 임시 파일을 지움
 *   (작업 892, docs/chromite/swing-data-transfer.md "실패한 내보내기는 다 된 것처럼 보이지 않음")
 */
public class DataExporterXLSX extends StreamExporterAbstract implements IAppendableDataExporter {

    private static final Log log = Log.getLog(DataExporterXLSX.class);

    private static final boolean HEADLESS_MODE = !fontsAvailable();

    private static final String PROP_HEADER = "header";
    private static final String PROP_NULL_STRING = "nullString";

    private static final String PROP_ROWNUMBER = "rownumber";
    private static final String PROP_BORDER = "border";
    private static final String PROP_HEADER_FONT = "headerfont";

    private static final String BINARY_FIXED = "[BINARY]";

    private static final String PROP_TRUESTRING = "trueString";
    private static final String PROP_FALSESTRING = "falseString";

    private static final String PROP_TRIM_STRINGS = "trimString";

    private static final String PROP_EXPORT_SQL = "exportSql";
    private static final String PROP_SPLIT_SQLTEXT = "splitSqlText";

    private static final String PROP_SPLIT_BYROWCOUNT = "splitByRowCount";
    private static final String PROP_SPLIT_BYCOL = "splitByColNum";

    private static final String PROP_DATE_FORMAT = "dateFormat";
    private static final String PROP_APPEND_STRATEGY = "appendStrategy";
    private static final String PROP_USE_DEFAULT_SPREADSHEET_NAMES = "useDefaultSpreadsheetNames";
    private static final String PROP_SHEET_NAME_PATTERN = "sheetNamePattern";

    private static final String VARIABLE_SHEET_NUMBER = "n";

    private static final int EXCEL2007MAXROWS = 1048575;
    private static final int EXCEL_MAX_CELL_CHARACTERS = 32767; // Total number of characters that a cell can contain - 32,767 characters
    // Column name in the cut-cells notice: a label can be as long as a cell text (a SQLite expression column is named by its text)
    private static final int NOTICE_MAX_COLUMN_NAME = 100;
    private static final int MINIMUM_LENGTH = 256 * 10;

    enum FontStyleProp {NONE, BOLD, ITALIC, STRIKEOUT, UNDERLINE}

    private static final int ROW_WINDOW = 100;
    private static final Date EXCEL_MIN_DATE = new GregorianCalendar(1900, Calendar.JANUARY, 1).getTime();
    private static final String DEFAULT_DATE_FORMAT = "MM/dd/yy";

    private String nullString;
    private String dateFormatString;

    private DBDAttributeBinding[] columns;
    private DBDAttributeDecorator decorator;

    private SXSSFWorkbook wb;

    private HeaderFormat headerFormat = HeaderFormat.LABEL;
    private boolean rowNumber = false;
    private String boolTrue = "true";
    private String boolFalse = "false";
    private boolean booleRedefined;
    private boolean trimStrings;
    private boolean exportSql = false;
    private boolean splitSqlText = false;
    private AppendStrategy appendStrategy = AppendStrategy.CREATE_NEW_SHEETS;
    private String exportTableName = WorksheetUtils.DEFAULT_SHEET_NAME;
    private String sheetNamePattern;

    private int splitByRowCount = EXCEL2007MAXROWS;
    private int splitByCol = 0;
    private int rowCount = 0;
    private int sheetIndex = 0;
    // Cells cut to EXCEL_MAX_CELL_CHARACTERS, told to the user after the rows (exportFooter): data cells with the first
    // one, and header cells (labels and descriptions)
    private int cutCells = 0;
    private int firstCutRow;
    private String firstCutColumn;
    private int cutHeaderCells = 0;

    private XSSFCellStyle style;
    private XSSFCellStyle styleDate;
    private XSSFCellStyle styleHeader;

    private HashMap<Object, Worksheet> worksheets;

    public static Map<String, Object> getDefaultProperties() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(DataExporterXLSX.PROP_ROWNUMBER, false);
        properties.put(DataExporterXLSX.PROP_BORDER, "THIN");
        properties.put(DataExporterXLSX.PROP_HEADER, HeaderFormat.LABEL.value);
        properties.put(DataExporterXLSX.PROP_NULL_STRING, null);
        properties.put(DataExporterXLSX.PROP_HEADER_FONT, "BOLD");
        properties.put(DataExporterXLSX.PROP_TRUESTRING, "true");
        properties.put(DataExporterXLSX.PROP_FALSESTRING, "false");
        properties.put(DataExporterXLSX.PROP_TRIM_STRINGS, "false");
        properties.put(DataExporterXLSX.PROP_EXPORT_SQL, false);
        properties.put(DataExporterXLSX.PROP_SPLIT_SQLTEXT, false);
        properties.put(DataExporterXLSX.PROP_SPLIT_BYROWCOUNT, EXCEL2007MAXROWS);
        properties.put(DataExporterXLSX.PROP_SPLIT_BYCOL, 0);
        properties.put(DataExporterXLSX.PROP_DATE_FORMAT, "");
        properties.put(DataExporterXLSX.PROP_APPEND_STRATEGY, AppendStrategy.CREATE_NEW_SHEETS.value);
        properties.put(DataExporterXLSX.PROP_USE_DEFAULT_SPREADSHEET_NAMES, true);
        properties.put(DataExporterXLSX.PROP_SHEET_NAME_PATTERN, "");
        return properties;
    }

    @Override
    public void init(IStreamDataExporterSite site) throws DBException {
        Map<String, Object> properties = site.getProperties();
        Object nullStringProp = properties.get(PROP_NULL_STRING);
        nullString = nullStringProp == null ? null : nullStringProp.toString();
        headerFormat = HeaderFormat.of(CommonUtils.toString(properties.get(PROP_HEADER)));
        rowNumber = CommonUtils.getBoolean(properties.get(PROP_ROWNUMBER), false);
        boolTrue = CommonUtils.toString(properties.get(PROP_TRUESTRING), Boolean.TRUE.toString());
        boolFalse = CommonUtils.toString(properties.get(PROP_FALSESTRING), Boolean.FALSE.toString());
        if (!Boolean.TRUE.toString().equals(boolTrue) || !Boolean.FALSE.toString().equals(boolFalse)) {
            booleRedefined = true;
        }
        trimStrings = CommonUtils.getBoolean(properties.get(PROP_TRIM_STRINGS), false);
        exportSql = CommonUtils.getBoolean(properties.get(PROP_EXPORT_SQL), false);
        splitSqlText = CommonUtils.getBoolean(properties.get(PROP_SPLIT_SQLTEXT), false);
        splitByRowCount = CommonUtils.toInt(properties.get(PROP_SPLIT_BYROWCOUNT), EXCEL2007MAXROWS);
        splitByCol = CommonUtils.toInt(properties.get(PROP_SPLIT_BYCOL), 0);
        appendStrategy = AppendStrategy.of(CommonUtils.toString(properties.get(PROP_APPEND_STRATEGY)));
        sheetNamePattern = CommonUtils.toString(properties.get(PROP_SHEET_NAME_PATTERN));

        if (wb == null) {
            wb = new SXSSFWorkbook(ROW_WINDOW);
        }

        worksheets = new HashMap<>(1);
        styleHeader = (XSSFCellStyle) wb.createCellStyle();

        BorderStyle border = CommonUtils.valueOf(
            BorderStyle.class,
            CommonUtils.toString(properties.get(PROP_BORDER), BorderStyle.THIN.name()),
            BorderStyle.THIN);

        FontStyleProp fontStyle = CommonUtils.valueOf(
            FontStyleProp.class,
            CommonUtils.toString(properties.get(PROP_HEADER_FONT), FontStyleProp.BOLD.name()),
            FontStyleProp.BOLD);

        styleHeader.setBorderTop(border);
        styleHeader.setBorderBottom(border);
        styleHeader.setBorderLeft(border);
        styleHeader.setBorderRight(border);

        XSSFFont fontBold = (XSSFFont) wb.createFont();

        switch (fontStyle) {
            case BOLD:
                fontBold.setBold(true);
                break;
            case ITALIC:
                fontBold.setItalic(true);
                break;
            case STRIKEOUT:
                fontBold.setStrikeout(true);
                break;
            case UNDERLINE:
                fontBold.setUnderline((byte) 3);
                break;
            default:
                break;
        }

        styleHeader.setFont(fontBold);

        style = (XSSFCellStyle) wb.createCellStyle();
        style.setBorderTop(border);
        style.setBorderBottom(border);
        style.setBorderLeft(border);
        style.setBorderRight(border);

        styleDate = (XSSFCellStyle) wb.createCellStyle();
        styleDate.setBorderTop(border);
        styleDate.setBorderBottom(border);
        styleDate.setBorderLeft(border);
        styleDate.setBorderRight(border);

        this.rowCount = 0;
        this.sheetIndex = 0;
        this.cutCells = 0;
        this.cutHeaderCells = 0;

        this.dateFormatString = CommonUtils.toString(properties.get(PROP_DATE_FORMAT), DEFAULT_DATE_FORMAT);
        styleDate.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat(dateFormatString));

        super.init(site);
    }

    @Override
    public void dispose() throws IOException {
        if (wb != null) {
            // Closed even if writing fails: it holds temporary files of the size of the workbook
            try (SXSSFWorkbook workbook = wb) {
                if (exportSql) {
                    Sheet sh = workbook.createSheet();
                    String[] sqlText = getSqlSheetTexts();
                    for (int sqlRownum = 0; sqlRownum < sqlText.length; sqlRownum++) {
                        Row row = sh.createRow(sqlRownum);
                        Cell newcell = row.createCell(0);
                        // Cut as exportFooter counted it for the notice
                        newcell.setCellValue(GeneralUtils.truncateText(sqlText[sqlRownum], EXCEL_MAX_CELL_CHARACTERS));
                    }
                }
                workbook.write(getSite().getOutputStream());
            } finally {
                wb = null;
            }
        }
        if (!CommonUtils.isEmpty(worksheets)) {
            for (Worksheet w : worksheets.values()) {
                w.dispose();
            }
            worksheets.clear();
        }
    }

    @Override
    public void exportHeader(DBCSession session) throws DBException {

        columns = getSite().getAttributes();
        if (headerFormat.hasDescription()) {
            DBSEntity srcEntity = DBUtils.getAdapter(DBSEntity.class, getSite().getSource());
            DBExecUtils.bindAttributes(session, srcEntity, null, columns, null);
        }
        decorator = GeneralUtils.adapt(getSite().getSource(), DBDAttributeDecorator.class);

        if (columns != null && columns.length > 0) {
            exportTableName = DTUtils.getTableName(columns[0].getDataSource(), getSite().getSource(), true,
                WorksheetUtils.DEFAULT_SHEET_NAME);
        }
    }

    private void printHeader(DBCResultSet resultSet, Worksheet wsh) throws DBException {
        final SXSSFSheet sh = (SXSSFSheet) wsh.getSh();

        if (appendStrategy == AppendStrategy.USE_EXISTING_SHEETS && getPhysicalNumberOfRows(sh) > 0) {
            return;
        }

        boolean hasDescription = false;
        if (headerFormat.hasDescription()) {
            // Read bindings to extract column descriptions
            boolean bindingsOk = true;
            DBDAttributeBindingMeta[] bindings = new DBDAttributeBindingMeta[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (columns[i] instanceof DBDAttributeBindingMeta) {
                    bindings[i] = (DBDAttributeBindingMeta) columns[i];
                } else {
                    bindingsOk = false;
                    break;
                }
            }
            if (bindingsOk) {
                final DBSEntity sourceEntity = GeneralUtils.adapt(getSite().getSource(), DBSEntity.class);
                if (sourceEntity != null) {
                    DBExecUtils.bindAttributes(resultSet.getSession(), sourceEntity, resultSet, bindings, null);
                }
            }

            for (DBDAttributeBinding column : columns) {
                if (!CommonUtils.isEmpty(column.getDescription())) {
                    hasDescription = true;
                    break;
                }
            }
        }

        if (!hasDescription && !headerFormat.hasLabel()) {
            return;
        }

        if (!HEADLESS_MODE) {
            sh.trackAllColumnsForAutoSizing();
        }

        int startCol = rowNumber ? 1 : 0;

        if (headerFormat.hasLabel()) {
            Row row = sh.createRow(wsh.getCurrentRow());
            for (int i = 0, columnsSize = columns.length; i < columnsSize; i++) {
                DBDAttributeBinding column = columns[i];

                String colName = column.getLabel();
                if (CommonUtils.isEmpty(colName)) {
                    colName = column.getName();
                }
                Cell cell = row.createCell(i + startCol, CellType.STRING);
                cell.setCellValue(cutHeaderText(colName));
                cell.setCellStyle(styleHeader);
            }
            wsh.incRow();
        }

        if (hasDescription) {
            Row descRow = sh.createRow(wsh.getCurrentRow());
            for (int i = 0, columnsSize = columns.length; i < columnsSize; i++) {
                Cell descCell = descRow.createCell(i + startCol, CellType.STRING);
                String description = columns[i].getDescription();
                descCell.setCellValue(cutHeaderText(CommonUtils.notEmpty(description)));
                descCell.setCellStyle(styleHeader);

                if (CommonUtils.isNotEmpty(description) && !HEADLESS_MODE) {
                    sh.autoSizeColumn(i);
                }
            }
            wsh.incRow();
        }

        try {
            sh.flushRows();
        } catch (IOException e) {
            throw new DBException("Error processing header", e);
        }

        if (!HEADLESS_MODE) {
            sh.untrackAllColumnsForAutoSizing();
        }
    }

    private void writeCellValue(Cell cell, Reader reader, DBDAttributeBinding column) throws IOException {
        try {
            StringBuilder sb = new StringBuilder();
            char buffer[] = new char[2000];
            for (;;) {
                int count = reader.read(buffer);
                if (count <= 0) {
                    break;
                }
                sb.append(buffer, 0, count);
            }
            cell.setCellValue(getPreparedString(sb.toString(), column));
        } finally {
            ContentUtils.close(reader);
        }
    }

    private Worksheet createSheet(DBCResultSet resultSet, Object colValue) throws DBException {
        final Sheet sheet;
        final Worksheet worksheet;
        if (appendStrategy == AppendStrategy.USE_EXISTING_SHEETS && sheetIndex < wb.getNumberOfSheets()) {
            sheet = wb.getSheetAt(sheetIndex++);
            worksheet = new Worksheet(sheet, colValue, getPhysicalNumberOfRows(sheet));
        } else {
            if (CommonUtils.isNotEmpty(sheetNamePattern)) {
                sheet = wb.createSheet(resolveSheetName());
            } else if (CommonUtils.toBoolean(getSite().getProperties().get(PROP_USE_DEFAULT_SPREADSHEET_NAMES), true)) {
                sheet = wb.createSheet();
            } else {
                sheet = wb.createSheet(WorksheetUtils.makeUniqueSheetName(wb, exportTableName));
            }

            worksheet = new Worksheet(sheet, colValue, 0);
        }
        printHeader(resultSet, worksheet);
        return worksheet;
    }

    @NotNull
    private String resolveSheetName() {
        String sheetName = GeneralUtils.replaceVariables(sheetNamePattern, variableName -> {
            if (VARIABLE_SHEET_NUMBER.equals(variableName)) {
                return String.valueOf(wb.getNumberOfSheets() + 1);
            }
            if (StreamTransferConsumer.VARIABLE_TABLE.equals(variableName)) {
                return exportTableName;
            }
            return null;
        });
        return WorksheetUtils.makeUniqueSheetName(wb, sheetName);
    }

    private Worksheet getWsh(DBCResultSet resultSet, Object[] row) throws DBException {
        Object colValue = ((splitByCol <= 0) || (splitByCol >= columns.length)) ? "" : row[splitByCol];
        Worksheet w = worksheets.get(colValue);
        if (w == null) {
            w = createSheet(resultSet, colValue);
            worksheets.put(w.getColumnVal(), w);
        } else {
            if (w.getCurrentRow() >= splitByRowCount) {
                w = createSheet(resultSet, colValue);
                worksheets.put(w.getColumnVal(), w);
            }
        }
        return w;
    }

    @Override
    public void exportRow(DBCSession session, DBCResultSet resultSet, Object[] row)
        throws DBException, IOException {

        Worksheet wsh = getWsh(resultSet, row);
        Row rowX = wsh.getSh().createRow(wsh.getCurrentRow());

        int startCol = 0;

        if (rowNumber) {

            Cell cell = rowX.createCell(startCol, CellType.NUMERIC);
            cell.setCellStyle(style);
            cell.setCellValue(String.valueOf(wsh.getCurrentRow()));
            startCol++;
        }

        for (int i = 0; i < row.length; i++) {
            DBDAttributeBinding column = columns[i];
            Cell cell = rowX.createCell(i + startCol, getCellType(column));
            cell.setCellStyle(getCellStyle(column, rowCount));

            if (DBUtils.isNullValue(row[i])) {
                if (!CommonUtils.isEmpty(nullString)) {
                    cell.setCellValue(cutDataText(nullString, column));
                } else {
                    cell.setCellValue("");
                }
            } else if (row[i] instanceof DBDContent) {
                DBDContent content = (DBDContent) row[i];
                try {
                    DBDContentStorage cs = content.getContents(session.getProgressMonitor());
                    if (cs == null) {
                        cell.setCellValue(DBConstants.NULL_VALUE_LABEL);
                    } else if (ContentUtils.isTextContent(content)) {
                        writeCellValue(cell, cs.getContentReader(), column);
                    } else {
                        cell.setCellValue(BINARY_FIXED);
                    }
                } finally {
                    content.release();
                }
            } else if (row[i] instanceof Boolean) {

                if (booleRedefined) {
                    cell.setCellValue(cutDataText((Boolean) row[i] ? boolTrue : boolFalse, column));
                } else {
                    cell.setCellValue((Boolean) row[i]);
                }

            } else if (row[i] instanceof Number) {

                cell.setCellValue(((Number) row[i]).doubleValue());

            } else if (row[i] instanceof Date dateVal) {
                if (dateVal.before(EXCEL_MIN_DATE)) {
                    SimpleDateFormat fmt = new SimpleDateFormat(dateFormatString);
                    String text = fmt.format(dateVal);
                    cell.setCellValue(cutDataText(text, column));
                } else {
                    cell.setCellValue(dateVal);
                    cell.setCellStyle(styleDate);
                }

            } else {
                String stringValue = super.getValueDisplayString(column, row[i]);
                cell.setCellValue(getPreparedString(stringValue, column));
            }

        }
        wsh.incRow();
        rowCount++;
    }

    private CellType getCellType(DBDAttributeBinding column) {
        switch (column.getDataKind()) {
        case NUMERIC:
            return CellType.NUMERIC;
        case BOOLEAN:
            return CellType.BOOLEAN;
        case STRING:
            return CellType.STRING;
        default:
            return CellType.BLANK;
        }
    }

    @Override
    public void exportFooter(DBRProgressMonitor monitor) throws DBException, IOException {
        if (wb != null && sheetIndex > 0) { // if any sheets are present, then sheetIndex > 0
            // Do it here because we can have a few sheets
            SXSSFSheet sheet = wb.getSheetAt(sheetIndex);
            HSSFFormulaEvaluator.evaluateAllFormulaCells(wb);
            if (!HEADLESS_MODE) {
                sheet.trackAllColumnsForAutoSizing();
            }
            for (int i = 0; i < columns.length; i++) {
                if (!HEADLESS_MODE) {
                    sheet.autoSizeColumn(i);
                }
                if (sheet.getColumnWidth(i) < MINIMUM_LENGTH) {
                    // Auto-size failed, use default minimum column width
                    sheet.setColumnWidth(i, MINIMUM_LENGTH);
                }
            }
            if (!HEADLESS_MODE) {
                sheet.untrackAllColumnsForAutoSizing();
            }
        }
        if (rowCount == 0) {
            exportRow(null, null, new Object[columns.length]);
        }
        int cutSqlCells = 0;
        if (exportSql && wb != null) {
            // The SQL text sheet is written by dispose(), after this notice
            for (String text : getSqlSheetTexts()) {
                if (text.length() > EXCEL_MAX_CELL_CHARACTERS) {
                    cutSqlCells++;
                }
            }
        }
        if (cutCells > 0 || cutHeaderCells > 0 || cutSqlCells > 0) {
            StringJoiner kinds = new StringJoiner(", ");
            if (cutCells > 0) {
                kinds.add(NLS.bind(DTMessages.data_exporter_xlsx_cells_cut_data, new Object[]{cutCells, firstCutRow, firstCutColumn}));
            }
            if (cutHeaderCells > 0) {
                kinds.add(NLS.bind(DTMessages.data_exporter_xlsx_cells_cut_header, cutHeaderCells));
            }
            if (cutSqlCells > 0) {
                kinds.add(NLS.bind(DTMessages.data_exporter_xlsx_cells_cut_sql, cutSqlCells));
            }
            Path file = getSite().getOutputFile();
            DBWorkbench.getPlatformUI().showWarningNotification(DTMessages.data_exporter_xlsx_cells_cut_title,
                NLS.bind(DTMessages.data_exporter_xlsx_cells_cut, file != null ? file.getFileName() : exportTableName, kinds.toString()));
        }
    }

    /**
     * The texts of the SQL text sheet ({@link #dispose}), one per row: the source's SQL, split into its lines with
     * Split SQL Text.
     */
    @NotNull
    private String[] getSqlSheetTexts() {
        String sql = getSite().getSource().getName();
        return splitSqlText ? sql.split("\n", wb.getSpreadsheetVersion().getMaxRows()) : new String[]{sql};
    }

    @Override
    public void importData(@NotNull IStreamDataExporterSite site) throws DBException {
        final Path file = site.getOutputFile();
        if (file == null || !Files.exists(file)) {
            return;
        }
        // Closed at once: the finished export replaces this file
        try (InputStream in = Files.newInputStream(file)) {
            wb = new SXSSFWorkbook(new XSSFWorkbook(in));
        } catch (Exception e) {
            throw new DBException("Error opening workbook", e);
        }
    }

    @Override
    public boolean shouldTruncateOutputFileBeforeExport() {
        return true;
    }

    private int getPhysicalNumberOfRows(@NotNull Sheet sheet) {
        return wb.getXSSFWorkbook().getSheetAt(wb.getSheetIndex(sheet)).getPhysicalNumberOfRows();
    }

    private String getPreparedString(@Nullable String cellValue, @NotNull DBDAttributeBinding column) {
        cellValue = cutDataText(cellValue, column);
        if (trimStrings && CommonUtils.isNotEmpty(cellValue)) {
            cellValue = cellValue.trim();
        }
        return cellValue;
    }

    /**
     * A data cell's text cut to {@link #EXCEL_MAX_CELL_CHARACTERS}, counted with the first cut cell for the notice.
     */
    @Nullable
    private String cutDataText(@Nullable String text, @NotNull DBDAttributeBinding column) {
        if (text != null && text.length() > EXCEL_MAX_CELL_CHARACTERS) {
            // We must truncate long strings from our side, otherwise we get the error of the insertion from the apache.poi library
            if (cutCells++ == 0) {
                firstCutRow = rowCount + 1;
                String name = CommonUtils.isEmpty(column.getLabel()) ? column.getName() : column.getLabel();
                firstCutColumn = name != null && name.length() > NOTICE_MAX_COLUMN_NAME ?
                    GeneralUtils.truncateText(name, NOTICE_MAX_COLUMN_NAME) + "…" : name;
            }
            return GeneralUtils.truncateText(text, EXCEL_MAX_CELL_CHARACTERS);
        }
        return text;
    }

    /**
     * A header cell's text (column label or description) cut to {@link #EXCEL_MAX_CELL_CHARACTERS}, counted for the notice.
     */
    @Nullable
    private String cutHeaderText(@Nullable String text) {
        if (text != null && text.length() > EXCEL_MAX_CELL_CHARACTERS) {
            cutHeaderCells++;
            return GeneralUtils.truncateText(text, EXCEL_MAX_CELL_CHARACTERS);
        }
        return text;
    }

    @NotNull
    private CellStyle getCellStyle(@NotNull DBDAttributeBinding attribute, int row) {
        if (decorator != null) {
            final String bg = decorator.getCellBackground(attribute, row);

            if (bg != null) {
                // Setting the foreground color sets the background color. Is this a bug/feature of POI?
                final XSSFCellStyle style = (XSSFCellStyle) this.style.copy();
                style.setFillForegroundColor(new XSSFColor(asColor(bg), new DefaultIndexedColorMap()));
                style.setFillPattern(FillPatternType.SOLID_FOREGROUND);

                return style;
            }
        }

        return style;
    }

    /**
     * A reimplementation of {@link org.eclipse.jface.resource.StringConverter#asRGB(String)}.
     * <p>
     * Let's keep it here until it will be required in other places too
     */
    @NotNull
    private static Color asColor(@NotNull String value) {
        final StringTokenizer tokenizer = new StringTokenizer(value, ",");
        final int r = Integer.parseInt(tokenizer.nextToken().trim());
        final int g = Integer.parseInt(tokenizer.nextToken().trim());
        final int b = Integer.parseInt(tokenizer.nextToken().trim());
        return new Color(r, g, b);
    }

    private enum AppendStrategy {
        CREATE_NEW_SHEETS("create new sheets"),
        USE_EXISTING_SHEETS("use existing sheets");

        private final String value;

        AppendStrategy(@NotNull String value) {
            this.value = value;
        }

        @NotNull
        public static AppendStrategy of(@NotNull String value) {
            for (AppendStrategy strategy : values()) {
                if (strategy.value.equals(value)) {
                    return strategy;
                }
            }

            return CREATE_NEW_SHEETS;
        }
    }

    private enum HeaderFormat {
        LABEL("label"),
        DESCRIPTION("description"),
        BOTH("both"),
        NONE("none");

        private final String value;

        HeaderFormat(@NotNull String value) {
            this.value = value;
        }

        @NotNull
        public static HeaderFormat of(@NotNull String value) {
            for (HeaderFormat format : values()) {
                if (format.value.equals(value)) {
                    return format;
                }
            }

            return LABEL;
        }

        public boolean hasLabel() {
            return this == LABEL || this == BOTH;
        }

        public boolean hasDescription() {
            return this == DESCRIPTION || this == BOTH;
        }
    }

    public static boolean fontsAvailable() {
        try {
            String[] fonts = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getAvailableFontFamilyNames();
            return fonts != null && fonts.length > 0;
        } catch (Throwable e) {
            log.error("Error checking available fonts", e);
            return false;
        }
    }
}
