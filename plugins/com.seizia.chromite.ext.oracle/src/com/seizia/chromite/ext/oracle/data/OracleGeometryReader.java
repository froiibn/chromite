/*
 * Chromite - Database Workbench
 * Copyright (C) 2026 Chromite contributors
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
package com.seizia.chromite.ext.oracle.data;

import com.seizia.chromite.model.DBUtils;
import com.seizia.chromite.model.gis.CircularArc;
import com.seizia.chromite.model.impl.jdbc.data.JDBCCollection;
import com.seizia.chromite.model.impl.jdbc.data.JDBCComposite;
import com.seizia.chromite.model.struct.DBSTypedObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the shape of an SDO_GEOMETRY that the server gave, for drawing it.
 * <p>
 * 설계: 표의 칸은 {@code SDO_GEOMETRY}를 객체 그대로 지니고, 표시·편집·복사·내보내기가 그 객체를 쓴다. 그래서 값 처리기를 바꾸지 않고, 그리는 쪽만
 * 이미 읽은 객체를 여기서 해석한다. 서버에 WKT를 다시 묻지 않는다: 쿼리가 하나 더 들고, 서버의 WKT에는 호가 없다.
 * <ul>
 *     <li>X와 Y만 읽는다. Z와 M은 그리지 않으므로 {@code SDO_GTYPE}의 차원 수만큼 건너뛰면 되고, M이 몇째인지는 결과에 영향이 없다.</li>
 *     <li>Oracle은 좌표계의 축 순서와 관계없이 경도를 X에 둔다(4326, 8307). 순서를 바꾸지 않는다.</li>
 *     <li>모르는 것(입체, 3차원 면, 사용자 정의 요소, NURBS, 차원이 없는 옛 {@code SDO_GTYPE}, 고리의 안팎을 모르는 요소 3)과 어긋난 요소 목록은
 *     짐작하지 않고 거절한다.</li>
 * </ul>
 * <p>
 * 변경 이력:
 * - 2027-01-02 처음 만듦 (작업 1384, docs/chromite/swing-result-charts-spatial.md "Oracle의 SDO_GEOMETRY")
 */
public final class OracleGeometryReader {

    private static final int ATTRIBUTE_COUNT = 5;
    // Offset, type and interpretation of an element in SDO_ELEM_INFO
    private static final int ELEMENT_SIZE = 3;

    private static final int ELEMENT_COMPOUND_LINE = 4;
    private static final int ELEMENT_COMPOUND_OUTER_RING = 1005;
    private static final int ELEMENT_COMPOUND_INNER_RING = 2005;

    // SDO_INTERPRETATION of a point: the direction of the point before it, not a place
    private static final int INTERPRETATION_DIRECTION = 0;
    // SDO_INTERPRETATION of lines and rings
    private static final int INTERPRETATION_ARCS = 2;
    private static final int INTERPRETATION_RECTANGLE = 3;
    private static final int INTERPRETATION_CIRCLE = 4;

    /**
     * 0 makes 12 segments per quadrant for every radius: they are never farther from the arc than 0.22 % of the radius, one
     * pixel for a radius of 450 pixels. A distance can't be given: the coordinates are degrees or metres, and a distance
     * that suits degrees makes tens of thousands of points of a large circle in metres.
     */
    private static final double ARC_TOLERANCE = 0;

    private final GeometryFactory factory;
    private final Coordinate[] points;
    private final int[] elements;
    private final int dimensions;

    private OracleGeometryReader(@NotNull GeometryFactory factory, int dimensions, @NotNull double[] elements, @NotNull double[] ordinates) {
        if (elements.length == 0 || elements.length % ELEMENT_SIZE != 0 || ordinates.length % dimensions != 0) {
            throw new IllegalArgumentException("SDO_GEOMETRY with " + elements.length + " element numbers and " + ordinates.length + " ordinates");
        }
        this.factory = factory;
        this.dimensions = dimensions;
        this.elements = new int[elements.length];
        for (int i = 0; i < elements.length; i++) {
            this.elements[i] = (int) elements[i];
        }
        this.points = new Coordinate[ordinates.length / dimensions];
        for (int i = 0; i < points.length; i++) {
            points[i] = new Coordinate(ordinates[i * dimensions], ordinates[i * dimensions + 1]);
        }
    }

    public static boolean isGeometryType(@NotNull DBSTypedObject type) {
        return OracleGeometryConverter.isGeometryType(type);
    }

    /**
     * The shape in X and Y, arcs as short straight lines.
     *
     * @throws IllegalArgumentException if the value is broken or has a shape that is not known here
     */
    @NotNull
    public static Geometry read(@NotNull JDBCComposite value) {
        Object[] attributes = value.getValues();
        if (attributes.length != ATTRIBUTE_COUNT) {
            throw new IllegalArgumentException("SDO_GEOMETRY with " + attributes.length + " attributes");
        }
        int type = (int) getNumber(attributes[0]);
        int dimensions = type / 1000;
        int shape = type % 100;
        if (dimensions < 2 || dimensions > 4 || shape < OracleGeometryConverter.SHAPE_POINT || shape > OracleGeometryConverter.SHAPE_MULTIPOLYGON) {
            throw new IllegalArgumentException("SDO_GTYPE " + type);
        }
        int srid = DBUtils.isNullValue(attributes[1]) ? 0 : (int) getNumber(attributes[1]);
        GeometryFactory factory = new GeometryFactory(new PrecisionModel(), srid);
        if (DBUtils.isNullValue(attributes[3]) && DBUtils.isNullValue(attributes[4])) {
            if (shape != OracleGeometryConverter.SHAPE_POINT || !(attributes[2] instanceof JDBCComposite point)) {
                throw new IllegalArgumentException("SDO_GEOMETRY without ordinates");
            }
            return factory.createPoint(new Coordinate(getNumber(point.getValues()[0]), getNumber(point.getValues()[1])));
        }
        return new OracleGeometryReader(factory, dimensions, getNumbers(attributes[3]), getNumbers(attributes[4])).readElements();
    }

    private static double getNumber(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        throw new IllegalArgumentException("SDO_GEOMETRY without a number where one is needed");
    }

    @NotNull
    private static double[] getNumbers(@Nullable Object value) {
        if (!(value instanceof JDBCCollection collection) || collection.isNull()) {
            throw new IllegalArgumentException("SDO_GEOMETRY without elements or ordinates");
        }
        double[] numbers = new double[collection.getItemCount()];
        for (int i = 0; i < numbers.length; i++) {
            numbers[i] = getNumber(collection.getItem(i));
        }
        return numbers;
    }

    @NotNull
    private Geometry readElements() {
        List<Geometry> parts = new ArrayList<>();
        LinearRing outerRing = null;
        List<LinearRing> innerRings = new ArrayList<>();
        for (int i = 0; i < elements.length; i += getSize(i)) {
            int type = elements[i + 1];
            if (outerRing != null && type != OracleGeometryConverter.ELEMENT_INNER_RING && type != ELEMENT_COMPOUND_INNER_RING) {
                parts.add(factory.createPolygon(outerRing, innerRings.toArray(LinearRing[]::new)));
                outerRing = null;
                innerRings.clear();
            }
            switch (type) {
                case OracleGeometryConverter.ELEMENT_POINT -> addPoints(parts, i);
                case OracleGeometryConverter.ELEMENT_LINE, ELEMENT_COMPOUND_LINE -> parts.add(factory.createLineString(readLine(i)));
                case OracleGeometryConverter.ELEMENT_OUTER_RING, ELEMENT_COMPOUND_OUTER_RING -> outerRing = readRing(i);
                case OracleGeometryConverter.ELEMENT_INNER_RING, ELEMENT_COMPOUND_INNER_RING -> {
                    if (outerRing == null) {
                        throw new IllegalArgumentException("Inner ring without an outer one");
                    }
                    innerRings.add(readRing(i));
                }
                default -> throw new IllegalArgumentException("SDO_ETYPE " + type);
            }
        }
        if (outerRing != null) {
            parts.add(factory.createPolygon(outerRing, innerRings.toArray(LinearRing[]::new)));
        }
        return factory.buildGeometry(parts);
    }

    private static boolean isCompound(int type) {
        return type == ELEMENT_COMPOUND_LINE || type == ELEMENT_COMPOUND_OUTER_RING || type == ELEMENT_COMPOUND_INNER_RING;
    }

    /**
     * How many numbers of the list the element takes, with the parts of a compound one.
     */
    private int getSize(int element) {
        int parts = isCompound(elements[element + 1]) ? elements[element + 2] : 0;
        if (parts < 0 || parts > (elements.length - element) / ELEMENT_SIZE - 1) {
            throw new IllegalArgumentException("Compound element of " + parts + " parts");
        }
        return ELEMENT_SIZE * (1 + parts);
    }

    private void addPoints(@NotNull List<Geometry> parts, int element) {
        Coordinate[] coordinates = getPoints(element, false);
        int count = elements[element + 2];
        if (count == INTERPRETATION_DIRECTION && !parts.isEmpty()) {
            return;
        }
        if (count != coordinates.length) {
            throw new IllegalArgumentException(coordinates.length + " points instead of " + count);
        }
        for (Coordinate coordinate : coordinates) {
            parts.add(factory.createPoint(coordinate));
        }
    }

    @NotNull
    private LinearRing readRing(int element) {
        Coordinate[] controls = getPoints(element, false);
        int interpretation = elements[element + 2];
        if (isCompound(elements[element + 1]) || interpretation != INTERPRETATION_RECTANGLE && interpretation != INTERPRETATION_CIRCLE) {
            return factory.createLinearRing(readLine(element));
        }
        if (controls.length != (interpretation == INTERPRETATION_RECTANGLE ? 2 : 3)) {
            throw new IllegalArgumentException("Rectangle or circle of " + controls.length + " points");
        }
        if (interpretation == INTERPRETATION_CIRCLE) {
            return factory.createLinearRing(makeCircle(controls[0], controls[1], controls[2]));
        }
        return factory.createLinearRing(new Coordinate[] {
            controls[0], new Coordinate(controls[1].x, controls[0].y), controls[1], new Coordinate(controls[0].x, controls[1].y), controls[0]});
    }

    @NotNull
    private Coordinate[] readLine(int element) {
        List<Coordinate> line = new ArrayList<>();
        if (isCompound(elements[element + 1])) {
            int end = element + getSize(element);
            for (int part = element + ELEMENT_SIZE; part < end; part += ELEMENT_SIZE) {
                if (elements[part + 1] != OracleGeometryConverter.ELEMENT_LINE) {
                    throw new IllegalArgumentException("SDO_ETYPE " + elements[part + 1] + " in a compound element");
                }
                // The parts share the point where they meet: it is stored once, as the first point of the next part
                addLine(line, getPoints(part, part + ELEMENT_SIZE < end), elements[part + 2]);
            }
        } else {
            addLine(line, getPoints(element, false), elements[element + 2]);
        }
        return line.toArray(Coordinate[]::new);
    }

    private static void addLine(@NotNull List<Coordinate> line, @NotNull Coordinate[] controls, int interpretation) {
        if (line.isEmpty()) {
            line.add(controls[0]);
        }
        if (interpretation == OracleGeometryConverter.INTERPRETATION_SIMPLE) {
            line.addAll(List.of(controls).subList(1, controls.length));
        } else if (interpretation == INTERPRETATION_ARCS && controls.length % 2 == 1) {
            for (int i = 2; i < controls.length; i += 2) {
                addArc(line, controls[i - 2], controls[i - 1], controls[i]);
            }
        } else {
            throw new IllegalArgumentException("SDO_INTERPRETATION " + interpretation + " with " + controls.length + " points");
        }
    }

    /**
     * The circle through three points, as four arcs: an arc needs a start and an end that differ.
     */
    @NotNull
    private static Coordinate[] makeCircle(@NotNull Coordinate first, @NotNull Coordinate second, @NotNull Coordinate third) {
        double x2 = second.x - first.x;
        double y2 = second.y - first.y;
        double x3 = third.x - first.x;
        double y3 = third.y - first.y;
        double area = 2 * (x2 * y3 - y2 * x3);
        if (area == 0) {
            throw new IllegalArgumentException("Circle through points on one line");
        }
        // The centre, seen from the first point
        double x = (y3 * (x2 * x2 + y2 * y2) - y2 * (x3 * x3 + y3 * y3)) / area;
        double y = (x2 * (x3 * x3 + y3 * y3) - x3 * (x2 * x2 + y2 * y2)) / area;
        Coordinate opposite = new Coordinate(first.x + 2 * x, first.y + 2 * y);
        List<Coordinate> circle = new ArrayList<>(List.of(first));
        addArc(circle, first, new Coordinate(first.x + x + y, first.y + y - x), opposite);
        addArc(circle, opposite, new Coordinate(first.x + x - y, first.y + y + x), first);
        return circle.toArray(Coordinate[]::new);
    }

    private static void addArc(@NotNull List<Coordinate> line, @NotNull Coordinate start, @NotNull Coordinate middle, @NotNull Coordinate end) {
        List<org.cugos.wkg.Coordinate> arc = new CircularArc(
            org.cugos.wkg.Coordinate.create2D(start.x, start.y),
            org.cugos.wkg.Coordinate.create2D(middle.x, middle.y),
            org.cugos.wkg.Coordinate.create2D(end.x, end.y)).linearize(ARC_TOLERANCE);
        // Its start point is in the line already
        for (org.cugos.wkg.Coordinate coordinate : arc.subList(1, arc.size())) {
            line.add(new Coordinate(coordinate.getX(), coordinate.getY()));
        }
    }

    /**
     * The points from the offset of the element to that of the next one.
     *
     * @param withNext also the first point of the next element
     */
    @NotNull
    private Coordinate[] getPoints(int element, boolean withNext) {
        int start = getFirstPoint(element);
        int next = element + getSize(element);
        int end = next < elements.length ? getFirstPoint(next) : points.length;
        if (start >= end) {
            throw new IllegalArgumentException("Element at " + elements[element] + " without points");
        }
        Coordinate[] result = new Coordinate[end - start + (withNext ? 1 : 0)];
        System.arraycopy(points, start, result, 0, result.length);
        return result;
    }

    private int getFirstPoint(int element) {
        int offset = elements[element] - 1;
        if (offset < 0 || offset % dimensions != 0 || offset / dimensions >= points.length) {
            throw new IllegalArgumentException("SDO_STARTING_OFFSET " + elements[element]);
        }
        return offset / dimensions;
    }
}
