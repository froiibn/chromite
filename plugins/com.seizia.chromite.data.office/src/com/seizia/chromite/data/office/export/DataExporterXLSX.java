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
import com.seizia.chromite.model.DBConstants;
import com.seizia.chromite.model.DBPDataSource;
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

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Time;
import java.time.LocalDateTime;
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
 *     <li>새 시트는 열자마자 읽을 수 있게 꾸민다: 머리글 행 고정·필터·인쇄할 때 반복, 열 너비, 인쇄 너비를 한 쪽에 맞춤. 머리글이 이미 있는
 *     시트에 덧붙일 때는 그 시트의 모양을 건드리지 않고 필터 범위만 늘린다. 열 너비는 시트마다 앞 {@value Worksheet#WIDTH_SAMPLE_ROWS}행의 글자 수로
 *     어림한다({@link Worksheet#fitCell}): POI의 자동 너비는 모든 칸을 글꼴로 재서 20만 행에서 1분 가까이 더 걸리고 글꼴이 없는 환경에서는
 *     쓸 수 없다. 날짜와 긴 수의 칸만은 끝까지 본다. 엑셀은 좁은 칸의 글은 자르고 "일반" 형식의 수는 줄여 보이지만, 형식을 정한 칸은
 *     {@code ####}로 보이기 때문이다.</li>
 *     <li>날짜 형식 {@value #DATE_FORMAT_BY_TYPE}(기본)은 값의 종류대로 날짜, 날짜와 시각, 시각을 나눠 쓴다. 형식 하나로는 시각이 사라지거나
 *     TIME이 1970년 날짜로 보인다. 저장된 작업에 남은 형식은 그대로 쓰되, 날짜가 든 형식은 TIME에 쓰지 않는다. 엑셀에 없는 1900년 전 날짜는
 *     CSV와 같은 글로 쓴다({@link #getFileDisplayString}): 두 자리 연도 형식으로 쓰면 1753년과 1953년이 같은 글이 된다.</li>
 *     <li>엑셀은 수를 {@value #EXCEL_DIGITS}자리까지만 보이고 뒤를 0으로 채운다: 16자리 카드 번호가 정확해 보이는 틀린 수가 된다. 그래서 자릿수가 더 많은
 *     정수와 소수, NaN·무한대는 글로 쓰고({@link #setNumber}) 나머지는 합계를 낼 수 있게 수로 둔다. 평균이나 나눗셈처럼 자릿수를 선언하지 않은
 *     소수는 끝자리만 잃으므로 수다. 12자리부터는 "일반" 형식이 {@code 1.23457E+12}로 보이므로 모든 자리를 보이는 형식을 준다
 *     ({@link #setNumberValue}).</li>
 *     <li>제목은 새 시트의 첫 행이고 머리글과 함께 고정하고 인쇄할 때 반복한다. 행이 있는 시트에 덧붙일 때는 쓰지 않는다. SQL 시트의 정보는
 *     쿼리를 실행한 시각이 아니라 내보낸 시각을 적는다: 결과 표가 받아 둔 행을 내보내면 쿼리는 더 전에 실행되었다.</li>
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
 * - 2026-12-27 Chromite: 머리글 고정·필터·열 너비·인쇄 설정, 종류별 날짜 형식, 15자리가 넘는 정수·소수와 1900년 전 날짜를 글로 씀. 행이 없는
 *   결과에 빈 행을 쓰지 않고, 그때 열 설명 머리글이 오류를 내지 않음. 시트 하나인 파일의 시트에 덧붙일 때 footer가 없는 시트를 찾다 내던 오류를
 *   없앰(작업 896, docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-28 Chromite: java.util.Date에 없는 시각도 날짜 칸으로 씀. 엑셀의 날짜에는 시간대가 없다
 *   (작업 983, docs/chromite/missing-times.md)
 * - 2026-12-28 Chromite: 결과 표가 가진 LOB 값(로컬 결과 집합)은 다른 형식처럼 놓지 않음 (작업 1024, docs/chromite/model-fixes.md
 *   "내보내기가 LOB 값을 놓는 때")
 * - 2026-12-28 Chromite: 시트의 제목과, SQL 시트의 내보낸 시각·연결·행 수(로드맵 8, docs/chromite/swing-data-transfer.md
 *   "읽기 좋은 Excel 파일")
 * - 2026-12-28 Chromite: 사용자가 원본에 준 이름을 시트 이름으로 씀(로드맵 8, docs/chromite/swing-data-transfer.md "여러 결과 내보내기")
 * - 2026-12-29 Chromite: 결과 표와 쿼리 기록의 Excel 내보내기는 세션 없이 써서 늘 실패함: 연결 이름을 세션이 아니라 열의 데이터 소스에서 읽음
 *   (앱 변경 1205, docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-29 Chromite: 칸의 글을 만드는 일을 하위 클래스가 바꿀 수 있게 함: 결과 표가 준 표시 글에 처리기가 {@code b'…'}를 한 번 더 붙였다
 *   (작업 1225, docs/chromite/swing-data-transfer.md "비트 열")
 * - 2026-12-29 Chromite: 글로 쓰는 시각에 기본 화면 형식이 줄인 소수 초를 채움 (작업 1285, docs/chromite/exact-times.md "Excel")
 */
public class DataExporterXLSX extends StreamExporterAbstract implements IAppendableDataExporter {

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
    private static final String PROP_TITLE = "title";

    private static final String VARIABLE_SHEET_NUMBER = "n";

    private static final int EXCEL2007MAXROWS = 1048575;
    private static final int EXCEL_MAX_CELL_CHARACTERS = 32767; // Total number of characters that a cell can contain - 32,767 characters
    // Column name in the cut-cells notice: a label can be as long as a cell text (a SQLite expression column is named by its text)
    private static final int NOTICE_MAX_COLUMN_NAME = 100;

    enum FontStyleProp {NONE, BOLD, ITALIC, STRIKEOUT, UNDERLINE}

    private static final int ROW_WINDOW = 100;
    private static final int EXCEL_MIN_YEAR = 1900;
    private static final Date EXCEL_MIN_DATE = new GregorianCalendar(EXCEL_MIN_YEAR, Calendar.JANUARY, 1).getTime();

    // Value of the date format property: the format of each value's type, instead of one for all
    private static final String DATE_FORMAT_BY_TYPE = "by column type";
    private static final String FORMAT_DATE = "yyyy-mm-dd";
    private static final String FORMAT_DATE_TIME = "yyyy-mm-dd hh:mm:ss";
    private static final String FORMAT_TIME = "hh:mm:ss";

    private static final short TITLE_FONT_SIZE = 14;
    private static final int INFO_VALUE_WIDTH = FORMAT_DATE_TIME.length() + 2;

    // Excel shows this many digits of a number and zeros for the rest
    private static final int EXCEL_DIGITS = 15;
    private static final long MAX_EXCEL_INTEGER = 999_999_999_999_999L;
    // A computed value below this one keeps its whole part and at least 6 decimals within the digits of Excel
    private static final BigDecimal MAX_COMPUTED_NUMBER = BigDecimal.valueOf(1_000_000_000);
    // Excel's General format shows 11 digits: from here on it has an exponent
    private static final double MIN_LONG_NUMBER = 1E11;

    private String nullString;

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
    // The user's name of the source: the sheet gets it instead of a default name
    @Nullable
    private String targetName;
    private String title;
    private LocalDateTime exportTime;
    private String connectionName;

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
    private XSSFCellStyle styleDateTime;
    private XSSFCellStyle styleTime;
    // Styles of long numbers, by their number of decimals
    private final Map<Integer, XSSFCellStyle> longNumberStyles = new HashMap<>();
    private XSSFCellStyle styleHeader;
    private XSSFCellStyle styleTitle;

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
        properties.put(DataExporterXLSX.PROP_DATE_FORMAT, DATE_FORMAT_BY_TYPE);
        properties.put(DataExporterXLSX.PROP_APPEND_STRATEGY, AppendStrategy.CREATE_NEW_SHEETS.value);
        properties.put(DataExporterXLSX.PROP_USE_DEFAULT_SPREADSHEET_NAMES, true);
        properties.put(DataExporterXLSX.PROP_SHEET_NAME_PATTERN, "");
        properties.put(DataExporterXLSX.PROP_TITLE, "");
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
        title = CommonUtils.toString(properties.get(PROP_TITLE)).strip();
        exportTime = LocalDateTime.now().withNano(0);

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

        if (!title.isEmpty()) {
            XSSFFont fontTitle = (XSSFFont) wb.createFont();
            fontTitle.setBold(true);
            fontTitle.setFontHeightInPoints(TITLE_FONT_SIZE);
            styleTitle = (XSSFCellStyle) wb.createCellStyle();
            styleTitle.setFont(fontTitle);
        }

        style = (XSSFCellStyle) wb.createCellStyle();
        style.setBorderTop(border);
        style.setBorderBottom(border);
        style.setBorderLeft(border);
        style.setBorderRight(border);

        longNumberStyles.clear();

        String dateFormat = CommonUtils.toString(properties.get(PROP_DATE_FORMAT));
        if (dateFormat.isBlank() || DATE_FORMAT_BY_TYPE.equals(dateFormat)) {
            styleDate = createDataStyle(FORMAT_DATE);
            styleDateTime = createDataStyle(FORMAT_DATE_TIME);
            styleTime = createDataStyle(FORMAT_TIME);
        } else {
            styleDate = createDataStyle(dateFormat);
            styleDateTime = styleDate;
            // A time has no date: a format with a day or a year would show 1900
            styleTime = dateFormat.matches("(?s).*[dDyY].*") ? createDataStyle(FORMAT_TIME) : styleDate;
        }

        this.rowCount = 0;
        this.sheetIndex = 0;
        this.cutCells = 0;
        this.cutHeaderCells = 0;

        super.init(site);
    }

    /**
     * The style of data cells with a date or number format.
     */
    @NotNull
    private XSSFCellStyle createDataStyle(@NotNull String format) {
        XSSFCellStyle dataStyle = (XSSFCellStyle) wb.createCellStyle();
        dataStyle.cloneStyleFrom(style);
        dataStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat(format));
        return dataStyle;
    }

    @Override
    public void dispose() throws IOException {
        if (wb != null) {
            // Closed even if writing fails: it holds temporary files of the size of the workbook
            try (SXSSFWorkbook workbook = wb) {
                if (exportSql) {
                    Sheet sh = workbook.createSheet();
                    int sqlRownum = 0;
                    for (String text : getSqlSheetTexts()) {
                        Cell newcell = sh.createRow(sqlRownum++).createCell(0);
                        // Cut as exportFooter counted it for the notice
                        newcell.setCellValue(GeneralUtils.truncateText(text, EXCEL_MAX_CELL_CHARACTERS));
                    }
                    writeExportInfo(workbook, sh, sqlRownum + 1);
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

    /**
     * Below the SQL, which stays in the first rows of the sheet.
     */
    private void writeExportInfo(@NotNull Workbook workbook, @NotNull Sheet sheet, int firstRow) {
        CellStyle timeStyle = workbook.createCellStyle();
        timeStyle.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat(FORMAT_DATE_TIME));
        timeStyle.setAlignment(HorizontalAlignment.LEFT);
        CellStyle countStyle = workbook.createCellStyle();
        countStyle.setAlignment(HorizontalAlignment.LEFT);
        Cell timeCell = createInfoCell(sheet, firstRow, DTMessages.data_exporter_xlsx_info_time);
        timeCell.setCellValue(exportTime);
        timeCell.setCellStyle(timeStyle);
        createInfoCell(sheet, firstRow + 1, DTMessages.data_exporter_xlsx_info_connection)
            .setCellValue(GeneralUtils.truncateText(CommonUtils.notEmpty(connectionName), EXCEL_MAX_CELL_CHARACTERS));
        Cell countCell = createInfoCell(sheet, firstRow + 2, DTMessages.data_exporter_xlsx_info_rows);
        countCell.setCellValue(rowCount);
        countCell.setCellStyle(countStyle);
        sheet.setColumnWidth(1, INFO_VALUE_WIDTH * Worksheet.WIDTH_UNIT);
    }

    @NotNull
    private static Cell createInfoCell(@NotNull Sheet sheet, int rowNumber, @NotNull String label) {
        Row row = sheet.createRow(rowNumber);
        row.createCell(0).setCellValue(label);
        return row.createCell(1);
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
            DBPDataSource dataSource = columns[0].getDataSource();
            // Not from the session: the result grid and the query history export without one, the history without a data source too
            connectionName = dataSource == null ? null : dataSource.getContainer().getName();
            exportTableName = DTUtils.getTableName(dataSource, getSite().getSource(), true,
                WorksheetUtils.DEFAULT_SHEET_NAME);
        }
        targetName = getSite().getTargetName();
        if (targetName != null) {
            exportTableName = targetName;
        }
    }

    private void printHeader(DBCResultSet resultSet, Worksheet wsh) throws DBException {
        final SXSSFSheet sh = (SXSSFSheet) wsh.getSh();

        if (appendStrategy == AppendStrategy.USE_EXISTING_SHEETS && getPhysicalNumberOfRows(sh) > 0) {
            return;
        }

        if (!title.isEmpty()) {
            Cell cell = sh.createRow(wsh.getCurrentRow()).createCell(0, CellType.STRING);
            cell.setCellValue(cutHeaderText(title));
            cell.setCellStyle(styleTitle);
            wsh.setTitle();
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
            // Without rows there is no result set, and exportHeader has bound the columns to the source
            if (bindingsOk && resultSet != null) {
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
                wsh.fitHeader(i + startCol, colName);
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
                wsh.fitHeader(i + startCol, description);
            }
            wsh.incRow();
        }
        wsh.setHeader(startCol + columns.length);

        try {
            sh.flushRows();
        } catch (IOException e) {
            throw new DBException("Error processing header", e);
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
            worksheet = new Worksheet(sheet, getXssfSheet(sheet), colValue, getPhysicalNumberOfRows(sheet));
        } else {
            if (CommonUtils.isNotEmpty(sheetNamePattern)) {
                sheet = wb.createSheet(resolveSheetName());
            } else if (targetName == null && CommonUtils.toBoolean(getSite().getProperties().get(PROP_USE_DEFAULT_SPREADSHEET_NAMES), true)) {
                sheet = wb.createSheet();
            } else {
                sheet = wb.createSheet(WorksheetUtils.makeUniqueSheetName(wb, exportTableName));
            }

            worksheet = new Worksheet(sheet, getXssfSheet(sheet), colValue, 0);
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
                w.finish();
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
            cell.setCellValue(String.valueOf(wsh.getCurrentRow() - wsh.getTitleRows()));
            wsh.fitCell(cell);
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
                    DTUtils.closeContents(resultSet, content);
                }
            } else if (row[i] instanceof Boolean) {

                if (booleRedefined) {
                    cell.setCellValue(cutDataText((Boolean) row[i] ? boolTrue : boolFalse, column));
                } else {
                    cell.setCellValue((Boolean) row[i]);
                }

            } else if (row[i] instanceof Number) {

                setNumber(wsh, cell, (Number) row[i], column);

            } else if (row[i] instanceof Date dateVal) {
                if (dateVal.before(EXCEL_MIN_DATE)) {
                    cell.setCellValue(cutDataText(getFileDisplayString(column, dateVal), column));
                } else if (dateVal instanceof Time) {
                    // The fraction of a day, without the day
                    cell.setCellValue(DateUtil.getExcelDate(dateVal) % 1);
                    cell.setCellStyle(styleTime);
                    wsh.fitFormatted(cell, cell.getCellStyle().getDataFormatString().length());
                } else {
                    cell.setCellValue(dateVal);
                    cell.setCellStyle(dateVal instanceof java.sql.Date ? styleDate : styleDateTime);
                    wsh.fitFormatted(cell, cell.getCellStyle().getDataFormatString().length());
                }

            } else if (row[i] instanceof LocalDateTime dateTime && isMissingTime(dateTime) && dateTime.getYear() >= EXCEL_MIN_YEAR) {
                cell.setCellValue(dateTime);
                cell.setCellStyle(styleDateTime);
                wsh.fitFormatted(cell, cell.getCellStyle().getDataFormatString().length());
            } else {
                String stringValue = getFileDisplayString(column, row[i]);
                cell.setCellValue(getPreparedString(stringValue, column));
            }
            wsh.fitCell(cell);
        }
        wsh.incRow();
        rowCount++;
    }

    /**
     * A number as a number if Excel shows all its digits, otherwise as text. A real or double is always a number. So is a
     * value with more decimals than its column declares: a computed one (AVG, a division), where only the tail is lost.
     */
    private void setNumber(
        @NotNull Worksheet wsh,
        @NotNull Cell cell,
        @NotNull Number number,
        @NotNull DBDAttributeBinding column
    ) {
        if (number instanceof Double d && Double.isFinite(d)
            || number instanceof Integer || number instanceof Short || number instanceof Byte
            || number instanceof Long l && l >= -MAX_EXCEL_INTEGER && l <= MAX_EXCEL_INTEGER) {
            setNumberValue(wsh, cell, number.doubleValue());
            return;
        }
        // Through the text, not doubleValue(): a float 0.1 is 0.1 and not 0.10000000149011612
        String text = number.toString();
        try {
            BigDecimal exact = new BigDecimal(text);
            double value = exact.doubleValue();
            if (isExcelNumber(exact, value, column)) {
                setNumberValue(wsh, cell, value);
                return;
            }
            text = exact.toPlainString();
        } catch (NumberFormatException e) {
            // NaN and infinity: Excel has no such numbers
        }
        cell.setCellValue(cutDataText(text, column));
    }

    private static boolean isExcelNumber(@NotNull BigDecimal exact, double value, @NotNull DBDAttributeBinding column) {
        BigDecimal digits = exact.stripTrailingZeros();
        if (digits.precision() <= EXCEL_DIGITS) {
            // Beyond the range of a double it is infinite or zero
            return Double.isFinite(value) && new BigDecimal(Double.toString(value)).compareTo(exact) == 0;
        }
        // Drivers report "no scale" as 0 (PostgreSQL, Oracle) or as a negative scale (Oracle)
        int declaredDecimals = Math.max(0, CommonUtils.toInt(column.getScale()));
        return digits.scale() > declaredDecimals && digits.abs().compareTo(MAX_COMPUTED_NUMBER) < 0;
    }

    /**
     * Writes a number, a long one with a format that shows its digits instead of an exponent. A number too long for the
     * widest column stays in the General format, which shortens it.
     */
    private void setNumberValue(@NotNull Worksheet wsh, @NotNull Cell cell, double value) {
        cell.setCellValue(value);
        if (Math.abs(value) < MIN_LONG_NUMBER) {
            return;
        }
        BigDecimal digits = new BigDecimal(Double.toString(value)).stripTrailingZeros();
        String text = digits.toPlainString();
        if (text.length() <= Worksheet.WIDTH_MAX) {
            cell.setCellStyle(longNumberStyles.computeIfAbsent(
                Math.max(0, digits.scale()),
                decimals -> createDataStyle(decimals == 0 ? "0" : "0." + "0".repeat(decimals))));
            wsh.fitFormatted(cell, text.length());
        }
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
            HSSFFormulaEvaluator.evaluateAllFormulaCells(wb);
        }
        if (rowCount == 0) {
            // The sheet with its header, without rows
            worksheets.put("", createSheet(null, ""));
        }
        worksheets.values().forEach(Worksheet::finish);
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
        return getXssfSheet(sheet).getPhysicalNumberOfRows();
    }

    @NotNull
    private XSSFSheet getXssfSheet(@NotNull Sheet sheet) {
        return wb.getXSSFWorkbook().getSheetAt(wb.getSheetIndex(sheet));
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
}
