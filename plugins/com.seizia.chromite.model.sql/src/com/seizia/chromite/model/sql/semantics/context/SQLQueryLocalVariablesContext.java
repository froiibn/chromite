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
package com.seizia.chromite.model.sql.semantics.context;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLDialectFeatures;
import com.seizia.chromite.model.sql.semantics.SQLQuerySymbolEntry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Immutable lexical snapshots of locally bound names, indexed by dialect-defined operation namespaces.
 * <p>
 * 변경 이력:
 * - 2026-12-30 Chromite: 이름을 적은 대로 두는 DB(SQLite, MySQL, SQL Server)에서는 대소문자를 가리지 않고 찾음. 트리거의 {@code NEW}를
 *   {@code new}로 쓰면 찾지 못했다 (작업 1363, docs/chromite/swing-sql-completion.md "트리거의 NEW와 OLD")
 * - 2026-12-29 Chromite: {@code @T}로 선언한 이름을 {@code @t}로도 찾음 (작업 1239, docs/chromite/swing-sql-completion.md "본문 안의 문장")
 */
public final class SQLQueryLocalVariablesContext {
    @NotNull
    private final SQLDialect dialect;
    @NotNull
    private final List<SQLDialectFeatures.LocalVariableNamespace> namespaces;
    @Nullable
    private final SQLQueryLocalVariablesContext parent;
    @NotNull
    private final Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> current;
    @NotNull
    private final Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> program;

    /**
     * Start with no declarations and validate that the dialect assigns every capability to exactly one namespace.
     * A capability must have an unambiguous lookup bucket even when a binding has several capabilities.
     */
    public SQLQueryLocalVariablesContext(@NotNull SQLDialect dialect) {
        this(dialect, List.copyOf(dialect.getDialectFeatures().getLocalVariableNamespaces()), null, Map.of(), Map.of());
        EnumSet<SQLDialectFeatures.LocalVariableCapability> seen = EnumSet.noneOf(SQLDialectFeatures.LocalVariableCapability.class);
        for (SQLDialectFeatures.LocalVariableNamespace namespace : this.namespaces) {
            if (!Collections.disjoint(seen, namespace.capabilities())) {
                throw new IllegalArgumentException("A local binding capability belongs to multiple namespaces");
            }
            seen.addAll(namespace.capabilities());
        }
        if (!seen.equals(EnumSet.allOf(SQLDialectFeatures.LocalVariableCapability.class))) {
            throw new IllegalArgumentException("A local binding capability has no namespace");
        }
    }

    /** Share immutable namespace indexes between snapshots; only the maps changed by an operation are replaced. */
    private SQLQueryLocalVariablesContext(
        @NotNull SQLDialect dialect,
        @NotNull List<SQLDialectFeatures.LocalVariableNamespace> namespaces,
        @Nullable SQLQueryLocalVariablesContext parent,
        @NotNull Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> current,
        @NotNull Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> program
    ) {
        this.dialect = dialect;
        this.namespaces = namespaces;
        this.parent = parent;
        this.current = current;
        this.program = program;
    }

    /** Begin a separate program so neither lexical nor program-visible declarations leak from the previous one. */
    @NotNull
    public SQLQueryLocalVariablesContext resetForProgram() {
        return new SQLQueryLocalVariablesContext(this.dialect, this.namespaces, null, Map.of(), Map.of());
    }

    /** Add a lexical frame while retaining the program-wide declarations already visible at this point. */
    @NotNull
    public SQLQueryLocalVariablesContext withNestedBlock() {
        return new SQLQueryLocalVariablesContext(this.dialect, this.namespaces, this, Map.of(), this.program);
    }

    /**
     * Carry program-visible declarations out of a nested block without exporting its lexical declarations.
     * Preserve names already present in this snapshot when merging branches, so later branches cannot replace them.
     */
    @NotNull
    public SQLQueryLocalVariablesContext withProgramVariablesFrom(@NotNull SQLQueryLocalVariablesContext nested) {
        if (this.program == nested.program) {
            return this;
        }
        Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> merged = new HashMap<>(this.program);
        nested.program.forEach((mask, bindings) -> {
            Map<String, SQLQueryLocalVariableInfo> names = new HashMap<>(merged.getOrDefault(mask, Map.of()));
            bindings.forEach(names::putIfAbsent);
            merged.put(mask, Map.copyOf(names));
        });
        return new SQLQueryLocalVariablesContext(this.dialect, this.namespaces, this.parent, this.current, Map.copyOf(merged));
    }

    /**
     * Index a declaration in every namespace intersecting its capabilities, in the lexical or program snapshot
     * selected by the dialect. Reject a collision in any such namespace before publishing any of the new maps,
     * so a multi-capability binding cannot become visible for only some of its operations.
     */
    @NotNull
    public SQLQueryLocalVariablesContext withLocalVariable(@NotNull SQLQueryLocalVariableInfo binding) {
        String key = this.key(binding.declaration());
        boolean programVisible = this.dialect.getDialectFeatures().getLocalVariableVisibility(binding.kind()) == SQLDialectFeatures.LocalVariableVisibility.PROGRAM;
        Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> target = programVisible ? this.program : this.current;
        Map<Set<SQLDialectFeatures.LocalVariableCapability>, Map<String, SQLQueryLocalVariableInfo>> updated = new HashMap<>(target);
        boolean inserted = false;
        for (SQLDialectFeatures.LocalVariableNamespace namespace : this.namespaces) {
            if (!Collections.disjoint(binding.kind().capabilities(), namespace.capabilities())) {
                Map<String, SQLQueryLocalVariableInfo> existing = target.getOrDefault(namespace.capabilities(), Map.of());
                if (existing.containsKey(key) || this.dialect.getDialectFeatures().getLocalVariableShadowing(binding.kind()) ==
                    SQLDialectFeatures.LocalVariableShadowing.REJECT_VISIBLE && this.findInNamespace(key, namespace.capabilities()) != null) {
                    return this;
                }
                Map<String, SQLQueryLocalVariableInfo> names = new HashMap<>(existing);
                names.put(key, binding);
                updated.put(namespace.capabilities(), Map.copyOf(names));
                inserted = true;
            }
        }
        if (!inserted) {
            return this;
        }
        return new SQLQueryLocalVariablesContext(this.dialect, this.namespaces, this.parent,
            programVisible ? this.current : Map.copyOf(updated), programVisible ? Map.copyOf(updated) : this.program);
    }

    @NotNull
    private String key(@NotNull SQLQuerySymbolEntry name) {
        String key = name.getName();
        // T-SQL variables are read without regard to case, as SQLQueryVariablesSubset does for script variables. A dialect that
        // changes the case of names has done so already; the others keep names as they are written and don't distinguish them by case
        return key.startsWith("@") || this.dialect.storesUnquotedCase() == DBPIdentifierCase.MIXED ? key.toLowerCase(Locale.ENGLISH) : key;
    }

    /**
     * Search one conflict namespace by name, checking this lexical frame, program declarations, then outer frames.
     * Return the first declaration regardless of capability: a nearer incompatible kind still masks an outer one.
     */
    @Nullable
    private SQLQueryLocalVariableInfo findInNamespace(
        @NotNull String name, @NotNull Set<SQLDialectFeatures.LocalVariableCapability> namespace
    ) {
        SQLQueryLocalVariableInfo binding = this.current.getOrDefault(namespace, Map.of()).get(name);
        if (binding != null) {
            return binding;
        }
        binding = this.program.getOrDefault(namespace, Map.of()).get(name);
        return binding != null ? binding : this.parent == null ? null : this.parent.findInNamespace(name, namespace);
    }

    /**
     * Choose the unique namespace for the requested operation, then check the nearest declaration's capabilities.
     * Do not search past an incompatible declaration: its name masks outer bindings in the same namespace.
     */
    @Nullable
    public SQLQueryLocalVariableInfo findLocalVariable(
        @NotNull SQLQuerySymbolEntry name, @NotNull SQLDialectFeatures.LocalVariableCapability capability
    ) {
        String key = this.key(name);
        for (SQLDialectFeatures.LocalVariableNamespace namespace : this.namespaces) {
            if (namespace.capabilities().contains(capability)) {
                SQLQueryLocalVariableInfo binding = this.findInNamespace(key, namespace.capabilities());
                return binding != null && binding.kind().capabilities().contains(capability) ? binding : null;
            }
        }
        return null;
    }

    @NotNull
    public List<SQLQueryLocalVariableInfo> getVisibleValueVariables() {
        return this.getVisibleVariables(SQLDialectFeatures.LocalVariableCapability.VALUE);
    }

    @NotNull
    public List<SQLQueryLocalVariableInfo> getVisibleRowsVariables() {
        return this.getVisibleVariables(SQLDialectFeatures.LocalVariableCapability.ROWS);
    }

    /**
     * Collect candidates from inner to outer lexical frames, followed by the program snapshot, in the namespace
     * for this operation. Record a name before testing its capability so an incompatible inner declaration still
     * masks an outer candidate; only declarations supporting the operation enter the result list.
     */
    @NotNull
    private List<SQLQueryLocalVariableInfo> getVisibleVariables(@NotNull SQLDialectFeatures.LocalVariableCapability capability) {
        List<SQLQueryLocalVariableInfo> visible = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (SQLQueryLocalVariablesContext frame = this; frame != null; frame = frame.parent) {
            for (SQLDialectFeatures.LocalVariableNamespace namespace : this.namespaces) {
                if (namespace.capabilities().contains(capability)) {
                    frame.current.getOrDefault(namespace.capabilities(), Map.of()).forEach((name, binding) -> {
                        if (names.add(name) && binding.kind().capabilities().contains(capability)) {
                            visible.add(binding);
                        }
                    });
                }
            }
        }
        for (SQLDialectFeatures.LocalVariableNamespace namespace : this.namespaces) {
            if (namespace.capabilities().contains(capability)) {
                this.program.getOrDefault(namespace.capabilities(), Map.of()).forEach((name, binding) -> {
                    if (names.add(name) && binding.kind().capabilities().contains(capability)) {
                        visible.add(binding);
                    }
                });
            }
        }
        return List.copyOf(visible);
    }
}
