/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2017 Andrew Khitrin (ahitrin@gmail.com)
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

import org.apache.poi.ss.usermodel.BuiltinFormats;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.NumberToTextConverter;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTAutoFilter;

import java.util.HashMap;
import java.util.Map;

/**
 * A sheet that an XLSX export writes, with its next row.
 *
 * 설계: 새 시트의 모양(머리글 고정·필터·반복 인쇄, 열 너비, 인쇄 맞춤)은 시트마다 다르므로 여기서 정한다. 행이 이미 있는 시트({@code firstRow > 0})는
 * 사용자가 꾸민 것일 수 있어 손대지 않되, 그 시트의 필터가 마지막 행에서 끝났으면 덧붙인 행까지 늘린다. 늘리지 않으면 엑셀에서 거르거나
 * 정렬할 때 새 행이 빠진다.
 *
 * 변경 이력:
 * - 2026-12-27 Chromite: 시트의 모양을 정함(작업 896, docs/chromite/swing-data-transfer.md "읽기 좋은 Excel 파일")
 * - 2026-12-28 Chromite: 머리글 위의 제목 행. 행 번호는 세지 않는다(로드맵 8, 같은 절)
 */
public class Worksheet {

    // Rows whose cells set the column widths. A wider text after them is cut on screen, a wider General number rounded
    static final int WIDTH_SAMPLE_ROWS = 100;
    static final int WIDTH_MAX = 60;
    // Characters a column needs besides its text: the padding of a cell, and the filter button of a header cell
    private static final int WIDTH_PADDING = 2;
    private static final int WIDTH_FILTER_BUTTON = 3;
    private static final int WIDTH_BOOLEAN = 5;
    private static final short FORMAT_GENERAL = (short) BuiltinFormats.getBuiltinFormat("General");
    // POI's unit of a column width: 1/256 of a character
    static final int WIDTH_UNIT = 256;

    private Sheet sh;
    private final XSSFSheet xssfSheet;
    private final Object columnVal;
    private final int firstRow;
    private int currentRow;
    private int titleRows;
    private int headerRows;
    private int columnCount;
    private final Map<Integer, Integer> columnWidths = new HashMap<>();

    /**
     * @param xssfSheet  the sheet that {@code sh} streams its rows to
     * @param currentRow the next row: above 0 for a sheet that has rows already
     */
    public Worksheet(@NotNull Sheet sh, @NotNull XSSFSheet xssfSheet, @Nullable Object columnVal, int currentRow) {
        this.sh = sh;
        this.xssfSheet = xssfSheet;
        this.columnVal = columnVal;
        this.firstRow = currentRow;
        this.currentRow = currentRow;
        if (isNew()) {
            sh.setFitToPage(true);
            sh.getPrintSetup().setFitWidth((short) 1);
            // As many pages down as the rows need
            sh.getPrintSetup().setFitHeight((short) 0);
        }
    }

    public Sheet getSh() {
        return sh;
    }

    public Object getColumnVal() {
        return columnVal;
    }

    public int getCurrentRow() {
        return currentRow;
    }

    public void incRow() {
        currentRow++;
    }

    private boolean isNew() {
        return firstRow == 0;
    }

    /**
     * The row just written is the title above the header.
     */
    void setTitle() {
        titleRows++;
        incRow();
    }

    int getTitleRows() {
        return titleRows;
    }

    /**
     * The rows written so far are the header: they stay on screen and are printed on each page.
     */
    void setHeader(int columnCount) {
        this.columnCount = columnCount;
        headerRows = currentRow;
        sh.createFreezePane(0, headerRows);
        sh.setRepeatingRows(new CellRangeAddress(0, headerRows - 1, -1, -1));
    }

    /**
     * Widens the column for a header text.
     */
    void fitHeader(int column, @Nullable String text) {
        fitColumn(column, getTextWidth(text) + WIDTH_FILTER_BUTTON);
    }

    /**
     * Widens the column of a data cell in the first rows.
     */
    void fitCell(@NotNull Cell cell) {
        if (currentRow - headerRows >= WIDTH_SAMPLE_ROWS) {
            return;
        }
        fitColumn(cell.getColumnIndex(), switch (cell.getCellType()) {
            case STRING -> getTextWidth(cell.getStringCellValue());
            // A formatted cell is not as wide as its number in General: fitFormatted
            case NUMERIC -> cell.getCellStyle().getDataFormat() != FORMAT_GENERAL ? 0
                : getTextWidth(NumberToTextConverter.toText(cell.getNumericCellValue()));
            case BOOLEAN -> WIDTH_BOOLEAN;
            default -> 0;
        });
    }

    /**
     * Widens the column of a date or a long number, in every row: Excel shows a formatted value that does not fit as
     * {@code ####}.
     *
     * @param length characters that the cell shows
     */
    void fitFormatted(@NotNull Cell cell, int length) {
        fitColumn(cell.getColumnIndex(), length);
    }

    private void fitColumn(int column, int textWidth) {
        int width = Math.min(textWidth, WIDTH_MAX) + WIDTH_PADDING;
        if (isNew() && width > columnWidths.getOrDefault(column, sh.getDefaultColumnWidth())) {
            columnWidths.put(column, width);
            sh.setColumnWidth(column, width * WIDTH_UNIT);
        }
    }

    /**
     * The width of a text in digits, up to {@link #WIDTH_MAX}: Korean, Chinese and Japanese letters take two.
     */
    private static int getTextWidth(@Nullable String text) {
        int width = 0;
        for (int i = 0; text != null && i < text.length() && width < WIDTH_MAX; i++) {
            width += isWide(text.charAt(i)) ? 2 : 1;
        }
        return width;
    }

    private static boolean isWide(char c) {
        return c >= 0x1100 && c <= 0x115F // Hangul Jamo
            || c >= 0x2E80 && c <= 0xD7A3 // CJK, Kana, Hangul syllables
            || c >= 0xF900 && c <= 0xFAFF // CJK compatibility ideographs
            || c >= 0xFF01 && c <= 0xFF60 // Full-width forms
            || c >= 0xFFE0 && c <= 0xFFE6;
    }

    /**
     * After the last row: the filter covers all rows.
     */
    void finish() {
        if (headerRows > 0) {
            sh.setAutoFilter(new CellRangeAddress(headerRows - 1, currentRow - 1, 0, columnCount - 1));
        } else if (!isNew() && currentRow > firstRow) {
            CTAutoFilter filter = xssfSheet.getCTWorksheet().getAutoFilter();
            CellRangeAddress range = filter == null ? null : CellRangeAddress.valueOf(filter.getRef());
            if (range != null && range.getLastRow() == firstRow - 1) {
                range.setLastRow(currentRow - 1);
                sh.setAutoFilter(range);
            }
        }
    }

    public void dispose() {
        sh = null;
    }
}
