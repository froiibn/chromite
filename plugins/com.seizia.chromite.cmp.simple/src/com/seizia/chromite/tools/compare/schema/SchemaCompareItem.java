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
package com.seizia.chromite.tools.compare.schema;

import com.seizia.chromite.model.struct.DBSObject;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One difference of a schema compare: an object that is only in the source, only in the target, or in both but different.
 *
 * 설계: 같은 객체는 항목으로 만들지 않는다(결과 트리와 스크립트에 쓸 것이 없음). 테이블은 열·키·외래 키·인덱스·트리거의 차이를
 * 자식 항목으로 갖고, 스크립트는 다른 테이블의 자식 선택만 따른다(테이블 전체를 다시 만들지 않는다).
 * 선택 기본값은 "대상에서 무언가 지워지는 항목"(대상에만 있음)과 대상의 행 보안을 끄는 항목만 꺼져 있다. 사용자가 일부러 골라야 스크립트에 들어간다.
 * 자식이 있는 항목(테이블, 인덱스만 다른 뷰)도 자기 차이(설명)를 가질 수 있다. 그 선택은 항목 자신의 것이라({@link #isOwnSelected})
 * 자식을 모두 끄고 설명만, 또는 설명을 끄고 자식만 스크립트에 넣을 수 있다.
 *
 * 변경 이력:
 * - 2026-11-08 최초 작성 (docs/chromite/schema-compare.md)
 * - 2026-12-06 UNIQUE 제약(UNIQUE_KEY)과 열의 자동 생성(AUTO_GENERATED: AUTO_INCREMENT, IDENTITY) 차이를 추가했다.
 *   둘 다 전에는 비교하지 않아 스크립트로 만든 테이블에서 빠져도 다시 비교하면 같다고 나왔다.
 * - 2026-12-20 설명(DESCRIPTION: SQL Server MS_Description, PostgreSQL·Oracle COMMENT, MySQL COMMENT) 차이와 자식이 있는 항목의 자기 선택
 *   ({@link #isOwnSelected})을 추가했다. 전에는 설명만 다른 객체가 같다고 나왔다 (작업 607, docs/chromite/schema-compare.md "설명")
 * - 2026-12-27 열의 정렬 규칙(COLLATION) 차이를 추가했다. MySQL·MariaDB에서는 문자 집합도 이것이 정한다
 *   (작업 881, docs/chromite/schema-compare.md "열의 문자 집합과 정렬 규칙")
 * - 2026-12-28 생성 열의 식(EXPRESSION), CHECK, 테이블 옵션(OPTIONS) 차이를 추가했다: SQLite의 저장된 정의에서 읽고, 스크립트는
 *   주석만 쓴다 (작업 960, docs/chromite/schema-compare.md "SQLite에서 알리기만 하는 차이")
 * - 2026-12-28 부분 인덱스의 조건(CONDITION) 차이를 추가했다 (작업 1029, docs/chromite/schema-compare.md "인덱스의 조건")
 * - 2026-12-28 MySQL과 MariaDB의 ON UPDATE 차이(ON_UPDATE)를 추가했다 (작업 1140, 같은 문서)
 * - 2026-12-29 MySQL과 MariaDB의 INVISIBLE 차이(VISIBILITY)를 추가했다 (작업 1145, 같은 문서)
 * - 2026-12-29 읽지 못해 비교할 수 없는 외래 키({@link #isUnread}) (작업 1146, docs/chromite/schema-compare.md "다른 스키마의 테이블을 가리키는 외래 키")
 * - 2026-12-29 SQL Server 열의 성질(ATTRIBUTES) 차이를 추가했다 (작업 1076, docs/chromite/schema-compare.md "SQL Server 열의 성질")
 * - 2026-12-29 테이블의 일부를 읽지 못함(UNREAD). {@link #isUnread}는 그 테이블의 열·키·인덱스에도 씀 (작업 1083, docs/chromite/unread-table-parts.md)
 * - 2026-12-29 서버가 읽기를 거절한 객체와 설명({@link #getUnreadReason}, {@link #getUnreadDescriptionReason}) (작업 1083, 같은 문서)
 * - 2026-12-29 메모리 최적화 테이블의 바꾸지 않는 열·키·인덱스({@link #isHeldInMemory}) (작업 1270, docs/chromite/schema-compare.md "메모리 최적화 테이블")
 * - 2026-12-29 CHECK 제약 조건 항목(CHECK) (작업 1154, docs/chromite/schema-compare.md "CHECK 제약 조건")
 * - 2027-01-02 행 보안(ROW_SECURITY)과 정책(POLICY) 항목. 대상의 행 보안을 끄는 항목도 꺼진 채 시작한다 (작업 1399,
 *   docs/chromite/schema-compare.md "PostgreSQL의 행 보안")
 */
public final class SchemaCompareItem {

    public enum Kind {
        TABLE,
        VIEW,
        ROUTINE,
        SEQUENCE,
        COLUMN,
        PRIMARY_KEY,
        UNIQUE_KEY,
        FOREIGN_KEY,
        CHECK,
        INDEX,
        TRIGGER,
        /**
         * Whether row security applies to a table, and to its owner. Both objects are the tables.
         */
        ROW_SECURITY,
        POLICY
    }

    public enum Status {
        ONLY_IN_SOURCE,
        ONLY_IN_TARGET,
        DIFFERENT
    }

    /**
     * What differs between the source and the target object.
     */
    public enum Property {
        TYPE,
        COLLATION,
        NULLABLE,
        DEFAULT,
        /**
         * What MySQL and MariaDB store in the column when another one of the row changes.
         */
        ON_UPDATE,
        /**
         * Whether {@code SELECT *} returns a column of MySQL and MariaDB.
         */
        VISIBILITY,
        AUTO_GENERATED,
        /**
         * What a SQL Server column is besides its type (SPARSE, COLUMN_SET, MASKED, ROWGUIDCOL), all in one text.
         */
        ATTRIBUTES,
        /**
         * The expression of a generated column.
         */
        EXPRESSION,
        /**
         * The conditions of a table's CHECK constraints that the other table does not have and that are no items of their own:
         * the script leaves them alone.
         */
        CHECK,
        /**
         * The condition of a partial index, or of a CHECK constraint with what follows it in the declaration (NOT ENFORCED), or
         * both conditions of a policy.
         */
        CONDITION,
        /**
         * Table options (SQLite STRICT, WITHOUT ROWID), what is turned on of a table's row security, or a policy but for its
         * conditions.
         */
        OPTIONS,
        COLUMNS,
        UNIQUE,
        REFERENCE,
        DELETE_RULE,
        UPDATE_RULE,
        DEFINITION,
        INCREMENT,
        MIN_VALUE,
        MAX_VALUE,
        /**
         * The object's description (comment); its values are the descriptions, null for none.
         */
        DESCRIPTION,
        /**
         * The names of the table's columns, keys and indexes that could not be read on a side: it may differ in more than is known.
         * Without values the server refused to read the whole object ({@link SchemaCompareItem#getUnreadReason}) or its description.
         */
        UNREAD
    }

    /**
     * @param sourceValue the value in the source (the script makes the target like it)
     * @param targetValue the value in the target now
     */
    public record Difference(@NotNull Property property, @Nullable String sourceValue, @Nullable String targetValue) {
    }

    private final Kind kind;
    private final String name;
    private final Status status;
    @Nullable
    private final DBSObject source;
    @Nullable
    private final DBSObject target;
    @Nullable
    private SchemaCompareItem parent;
    private final List<SchemaCompareItem> children = new ArrayList<>();
    private final List<Difference> differences = new ArrayList<>();
    private boolean selected;
    private boolean unread;
    private boolean heldInMemory;
    @Nullable
    private String unreadReason;
    @Nullable
    private String unreadDescriptionReason;

    SchemaCompareItem(@NotNull Kind kind, @NotNull String name, @NotNull Status status, @Nullable DBSObject source, @Nullable DBSObject target) {
        this.kind = kind;
        this.name = name;
        this.status = status;
        this.source = source;
        this.target = target;
        this.selected = status != Status.ONLY_IN_TARGET;
    }

    @NotNull
    public Kind getKind() {
        return kind;
    }

    @NotNull
    public String getName() {
        return name;
    }

    @NotNull
    public Status getStatus() {
        return status;
    }

    @Nullable
    public DBSObject getSource() {
        return source;
    }

    @Nullable
    public DBSObject getTarget() {
        return target;
    }

    @Nullable
    public SchemaCompareItem getParent() {
        return parent;
    }

    @NotNull
    public List<SchemaCompareItem> getChildren() {
        return Collections.unmodifiableList(children);
    }

    @NotNull
    public List<Difference> getDifferences() {
        return Collections.unmodifiableList(differences);
    }

    /**
     * True when the item goes into the script. A table with child differences is selected when one of its children is, or
     * its own differences are ({@link #isOwnSelected}).
     */
    public boolean isSelected() {
        if (!children.isEmpty()) {
            return isOwnSelected() || children.stream().anyMatch(SchemaCompareItem::isSelected);
        }
        return selected;
    }

    /**
     * True when the item's own differences (not its children's) go into the script; false when it has none.
     */
    public boolean isOwnSelected() {
        return selected && !differences.isEmpty();
    }

    /**
     * Selects the item and all its children.
     */
    public void setSelected(boolean selected) {
        this.selected = selected;
        for (SchemaCompareItem child : children) {
            child.setSelected(selected);
        }
    }

    /**
     * True for an item that can't be compared: the script leaves the target's object as it is and says so. A foreign key when
     * one of the sides has it, or another key of the table that may be the same, without the table it references; a column, key,
     * CHECK or index when one of the sides could not read all that this one could be the same as or depends on ({@link Property#UNREAD});
     * a routine when the parameters of one of its name could not be read; any object whose own read the server refused
     * ({@link #getUnreadReason}).
     */
    public boolean isUnread() {
        return unread;
    }

    void setUnread() {
        unread = true;
    }

    /**
     * True for a column, key or index of a table that is memory-optimized (SQL Server) on one of the sides, when the script leaves
     * it alone: the server refuses its statement, or takes the drop and not what should replace it.
     */
    boolean isHeldInMemory() {
        return heldInMemory;
    }

    void setHeldInMemory() {
        heldInMemory = true;
    }

    /**
     * Holds the item because the server refused to read one of its objects: what was found until then may be half of it.
     */
    void setUnread(@NotNull String reason) {
        unread = true;
        unreadReason = reason;
        children.clear();
        differences.clear();
        addDifference(Property.UNREAD, null, null);
    }

    /**
     * Why the server refused to read the object, null when it didn't.
     */
    @Nullable
    String getUnreadReason() {
        return unreadReason;
    }

    /**
     * Leaves the description out of the comparison: the rest of the object is compared.
     */
    void setDescriptionUnread(@NotNull String reason) {
        unreadDescriptionReason = reason;
        addDifference(Property.UNREAD, null, null);
    }

    @Nullable
    String getUnreadDescriptionReason() {
        return unreadDescriptionReason;
    }

    void addChild(@NotNull SchemaCompareItem child) {
        child.parent = this;
        children.add(child);
    }

    void addDifference(@NotNull Property property, @Nullable String sourceValue, @Nullable String targetValue) {
        differences.add(new Difference(property, sourceValue, targetValue));
    }

    @Override
    public String toString() {
        return kind + " " + name + " " + status;
    }
}
