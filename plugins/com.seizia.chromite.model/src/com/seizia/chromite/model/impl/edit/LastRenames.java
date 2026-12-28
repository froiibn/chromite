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
package com.seizia.chromite.model.impl.edit;

import com.seizia.chromite.Log;
import com.seizia.chromite.model.DBPIdentifierCase;
import com.seizia.chromite.model.DBPNamedObject;
import com.seizia.chromite.model.DBPObject;
import com.seizia.chromite.model.edit.DBECommand;
import com.seizia.chromite.model.edit.DBECommandRename;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext.CommandInfo;
import com.seizia.chromite.model.impl.edit.AbstractCommandContext.CommandQueue;
import com.seizia.chromite.model.messages.ModelMessages;
import com.seizia.chromite.model.runtime.VoidProgressMonitor;
import com.seizia.chromite.model.sql.SQLDialect;
import com.seizia.chromite.model.sql.SQLUtils;
import com.seizia.chromite.model.struct.DBSEntityAssociation;
import com.seizia.chromite.model.struct.DBSEntityAttribute;
import com.seizia.chromite.model.struct.DBSEntityAttributeRef;
import com.seizia.chromite.model.struct.DBSEntityReferrer;
import com.seizia.chromite.model.struct.DBSObject;
import org.eclipse.osgi.util.NLS;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The end of a save: the renames whose objects keep their names in the model until then ({@link DBECommandRename#isRunLast}),
 * and what can only run after some of them.
 *
 * 설계: 모델이 저장까지 서버의 이름을 지키므로 다른 문장은 모두 옛 이름으로 쓰이고 이름 바꾸기보다 먼저 실행된다. 끝에서는 순서가 이름으로 정해진다.
 * <ul>
 *     <li>다른 개체가 내놓을 이름을 받는 이름 바꾸기는 그 개체 뒤에 온다(b→x, c→b). 서로 이름을 맞바꾸면(a→b, b→a) 순서가 없으므로 임시 이름을
 *     거친다({@link RenameCycleCommand}).</li>
 *     <li>이름을 바꾼 열의 옛 이름을 받는 새 열과, 그 새 열을 쓰는 키·인덱스는 그 이름 바꾸기 뒤에 온다. 사용자가 적은 식이 새 이름을 쓰는 변경도
 *     그렇다({@link AbstractCommandContext#isNameTyped}).</li>
 *     <li>뒤로 간 문장이 다른 열을 모델의 옛 이름으로 쓰면 그 열의 이름 바꾸기보다 먼저여야 한다. 둘을 함께 지킬 수 없으면 첫 문장 전에 거절한다
 *     ({@link #getConflict}).</li>
 * </ul>
 *
 * 변경 이력:
 * - 2026-12-28 최초 작성: 저장하지 않은 열·키·인덱스 이름을 모델에 넣지 않게 하면서, 이름을 맞바꾸는 저장도 되게 함 (작업 1127·1080,
 *   docs/chromite/swing-table-designer.md "열·키·인덱스의 새 이름도 저장까지 디자이너에만")
 */
final class LastRenames {

    private static final Log log = Log.getLog(LastRenames.class);

    /**
     * A rename (or a cycle of them), or the commands of an object that can't run before some rename.
     */
    private static final class Step {
        final CommandQueue queue;
        // Of a rename
        final List<DBECommandRename> renames = new ArrayList<>();
        // Steps that have to run before this one
        final Set<Step> after = Collections.newSetFromMap(new IdentityHashMap<>());

        Step(@NotNull CommandQueue queue) {
            this.queue = queue;
        }

        boolean isRename() {
            return !renames.isEmpty();
        }
    }

    private final AbstractCommandContext context;
    private final List<CommandQueue> queues;
    private final List<Step> steps = new ArrayList<>();
    // The renames that change something, by object
    private final Map<DBPObject, DBECommandRename> renames = new IdentityHashMap<>();
    @Nullable
    private String conflict;

    private LastRenames(@NotNull AbstractCommandContext context, @NotNull List<CommandQueue> queues) {
        this.context = context;
        this.queues = queues;
    }

    /**
     * Moves the last renames, and the commands that have to follow them, to the end of the queues. Without such a rename the
     * queues stay as they are.
     */
    @NotNull
    static LastRenames arrange(@NotNull AbstractCommandContext context, @NotNull List<CommandQueue> queues) {
        LastRenames result = new LastRenames(context, queues);
        result.takeRenames();
        if (!result.renames.isEmpty()) {
            result.joinCycles();
            result.takeFollowers();
            result.checkOldNames();
        }
        result.append();
        return result;
    }

    /**
     * Why the changes can't be saved together, or null.
     */
    @Nullable
    String getConflict() {
        return conflict;
    }

    /**
     * The new names of the objects that are renamed, by object.
     */
    @NotNull
    Map<DBPObject, String> getNewNames() {
        Map<DBPObject, String> names = new IdentityHashMap<>();
        renames.forEach((object, rename) -> names.put(object, rename.getNameOnServer()));
        return names;
    }

    // A rename merged into another one runs in its place, so it moves too
    private void takeRenames() {
        for (CommandQueue queue : List.copyOf(queues)) {
            Step step = new Step(new CommandQueue(queue.objectManager, null, queue.getObject()));
            for (CommandInfo cmd : List.copyOf(queue.commands)) {
                if (AbstractCommandContext.getMergeTarget(cmd).command instanceof DBECommandRename rename && rename.isRunLast()) {
                    queue.commands.remove(cmd);
                    step.queue.commands.add(cmd);
                    if (!step.renames.contains(rename)) {
                        step.renames.add(rename);
                    }
                    if (!rename.getNameOnServer().equals(getName(queue.getObject()))) {
                        renames.put(queue.getObject(), rename);
                    }
                }
            }
            if (step.isRename()) {
                steps.add(step);
            }
        }
    }

    /**
     * Makes one step of the renames that wait for each other in a circle, and lets every other one wait for the rename that
     * frees its new name.
     */
    private void joinCycles() {
        for (Step first : List.copyOf(steps)) {
            List<Step> cycle = new ArrayList<>();
            Step step = first;
            while (step != null && !cycle.contains(step)) {
                cycle.add(step);
                step = findOwner(step);
            }
            if (step != first || cycle.size() < 2 || !steps.contains(first)) {
                continue;
            }
            // Each takes the name of the next one. The first gets the temporary name, then the last one can have its name
            RenameCycleCommand command = new RenameCycleCommand(
                cycle.stream().map(member -> member.renames.getLast()).toList(), name -> isReserved(first.queue.getObject(), name));
            CommandInfo cycleInfo = new CommandInfo(command, null);
            Step joined = new Step(new CommandQueue(first.queue.objectManager, null, first.queue.getObject()));
            for (Step member : cycle) {
                for (CommandInfo cmd : member.queue.commands) {
                    CommandInfo target = AbstractCommandContext.getMergeTarget(cmd);
                    if (target != cycleInfo) {
                        target.mergedBy = cycleInfo;
                    }
                }
                joined.queue.commands.addAll(member.queue.commands);
                joined.renames.addAll(member.renames);
            }
            steps.set(steps.indexOf(first), joined);
            steps.removeAll(cycle);
        }
        for (Step step : steps) {
            Step owner = findOwner(step);
            if (owner != null && owner != step) {
                step.after.add(owner);
            }
        }
    }

    /**
     * The rename of the object that has the name this one takes.
     */
    @Nullable
    private Step findOwner(@NotNull Step step) {
        for (DBECommandRename rename : step.renames) {
            DBPObject object = ((DBECommand<?>) rename).getObject();
            if (!renames.containsKey(object)) {
                continue;
            }
            for (Step other : steps) {
                if (other != step && other.renames.stream().anyMatch(r -> frees(r, object, rename.getNameOnServer()))) {
                    return other;
                }
            }
        }
        return null;
    }

    private boolean frees(@NotNull DBECommandRename rename, @NotNull DBPObject taker, @NotNull String name) {
        DBPObject object = ((DBECommand<?>) rename).getObject();
        return renames.containsKey(object) && object != taker && isInSameNamespace(object, taker)
            && isSameName(object, getName(object), name);
    }

    /**
     * Takes the commands of an object to the end when it needs a name that a rename frees or gives, or another new object
     * that does.
     */
    private void takeFollowers() {
        List<Step> followers = new ArrayList<>();
        boolean found = true;
        while (found) {
            found = false;
            for (CommandQueue queue : List.copyOf(queues)) {
                if (queue.commands.isEmpty()) {
                    continue;
                }
                Step step = new Step(queue);
                for (Step rename : steps) {
                    if (rename.renames.stream().anyMatch(r -> needs(queue, r))) {
                        step.after.add(rename);
                    }
                }
                addNeededFollowers(step, followers);
                if (!step.after.isEmpty()) {
                    queues.remove(queue);
                    followers.add(step);
                    found = true;
                }
            }
        }
        for (Step follower : followers) {
            addNeededFollowers(follower, followers);
            // It names the other objects as the model does: by their old names
            Set<DBSObject> used = getUsedObjects(follower.queue);
            for (Step rename : steps) {
                if (rename.renames.stream().map(r -> ((DBECommand<?>) r).getObject())
                    .anyMatch(object -> renames.containsKey(object) && used.contains(object))) {
                    rename.after.add(follower);
                }
            }
        }
        steps.addAll(followers);
        // The new name of a table comes after everything in it
        for (Step step : steps) {
            for (Step other : steps) {
                if (step != other && step.isRename() && isBelow(other.queue.getObject(), step.queue.getObject())) {
                    step.after.add(other);
                }
            }
        }
    }

    private void addNeededFollowers(@NotNull Step step, @NotNull List<Step> followers) {
        Set<DBSObject> used = getUsedObjects(step.queue);
        for (Step follower : followers) {
            if (follower != step && isNew(follower.queue.getObject()) && (used.contains(follower.queue.getObject())
                || follower.queue.getObject() instanceof DBSEntityAttribute && isNameTyped(step.queue, getName(follower.queue.getObject()), false))) {
                step.after.add(follower);
            }
        }
    }

    private boolean needs(@NotNull CommandQueue queue, @NotNull DBECommandRename rename) {
        DBPObject object = queue.getObject();
        DBPObject renamed = ((DBECommand<?>) rename).getObject();
        if (!renames.containsKey(renamed)) {
            return false;
        }
        return isNew(object) && frees(rename, object, getName(object))
            || renamed instanceof DBSEntityAttribute && isNameTyped(queue, rename.getNameOnServer(), false);
    }

    /**
     * Refuses an expression with the old name of a renamed column that no column has any more: the server would still accept it
     * before the rename, and then some servers refuse the rename.
     */
    private void checkOldNames() {
        List<CommandQueue> all = new ArrayList<>(queues);
        steps.stream().filter(step -> !step.isRename()).forEach(step -> all.add(step.queue));
        renames.forEach((object, rename) -> {
            String oldName = getName(object);
            if (conflict != null || !(object instanceof DBSEntityAttribute) || isSameName(object, oldName, rename.getNameOnServer())
                || isReserved(object, oldName)) {
                return;
            }
            for (CommandQueue queue : all) {
                if (isNameTyped(queue, oldName, true)) {
                    conflict = NLS.bind(ModelMessages.error_save_old_name,
                        new Object[]{getName(queue.getObject()), oldName, rename.getNameOnServer()});
                    return;
                }
            }
        });
    }

    /**
     * Whether a renamed or a new object of the same kind has this name when the save is done.
     */
    private boolean isReserved(@NotNull DBPObject sibling, @NotNull String name) {
        if (renames.entrySet().stream().anyMatch(entry -> isInSameNamespace(entry.getKey(), sibling)
            && isSameName(sibling, entry.getValue().getNameOnServer(), name))) {
            return true;
        }
        List<CommandQueue> all = new ArrayList<>(queues);
        steps.forEach(step -> all.add(step.queue));
        return all.stream().map(CommandQueue::getObject)
            .anyMatch(object -> isNew(object) && isInSameNamespace(object, sibling) && isSameName(sibling, getName(object), name));
    }

    private void append() {
        List<Step> open = new ArrayList<>(steps);
        while (!open.isEmpty()) {
            Step next = open.stream().filter(step -> Collections.disjoint(open, step.after)).findFirst().orElse(null);
            if (next == null) {
                next = open.getFirst();
                if (conflict == null) {
                    conflict = describeConflict(open);
                }
            }
            open.remove(next);
            queues.add(next.queue);
        }
    }

    @NotNull
    private String describeConflict(@NotNull List<Step> open) {
        Set<String> objects = new LinkedHashSet<>();
        Set<String> names = new LinkedHashSet<>();
        for (Step step : open) {
            if (!step.isRename()) {
                objects.add(getName(step.queue.getObject()));
            }
            for (DBECommandRename rename : step.renames) {
                if (renames.containsKey(((DBECommand<?>) rename).getObject())) {
                    names.add(getName(((DBECommand<?>) rename).getObject()) + " -> " + rename.getNameOnServer()); //$NON-NLS-1$
                }
            }
        }
        return NLS.bind(ModelMessages.error_save_rename_first, String.join(", ", objects), String.join(", ", names)); //$NON-NLS-1$ //$NON-NLS-2$
    }

    //////////////////////////////////////////////////////////
    // Objects and names

    private boolean isNameTyped(@NotNull CommandQueue queue, @NotNull String name, boolean certain) {
        for (CommandInfo cmd : queue.commands) {
            if (context.isNameTyped(AbstractCommandContext.getMergeTarget(cmd).command, name, certain)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The objects of the same table that the commands name: the object itself, and the columns of a key, index or foreign key.
     */
    @NotNull
    private static Set<DBSObject> getUsedObjects(@NotNull CommandQueue queue) {
        Set<DBSObject> used = Collections.newSetFromMap(new IdentityHashMap<>());
        if (queue.getObject() instanceof DBSObject object) {
            used.add(object);
            addColumns(object, used);
            if (object instanceof DBSEntityAssociation association && association.getReferencedConstraint() != null
                && association.getReferencedConstraint().getParentObject() == object.getParentObject()) {
                used.add(association.getReferencedConstraint());
                addColumns(association.getReferencedConstraint(), used);
            }
        }
        return used;
    }

    private static void addColumns(@NotNull DBSObject object, @NotNull Set<DBSObject> used) {
        if (!(object instanceof DBSEntityReferrer referrer)) {
            return;
        }
        try {
            // Of an object the model has: nothing to read
            Collection<? extends DBSEntityAttributeRef> references = referrer.getAttributeReferences(new VoidProgressMonitor());
            for (DBSEntityAttributeRef reference : CommonUtils.safeCollection(references)) {
                if (reference.getAttribute() != null) {
                    used.add(reference.getAttribute());
                }
            }
        } catch (Exception e) {
            log.debug("Can't get the columns of " + object.getName(), e);
        }
    }

    private static boolean isNew(@NotNull DBPObject object) {
        return object instanceof DBSObject structObject && !structObject.isPersisted();
    }

    @NotNull
    private static String getName(@NotNull DBPObject object) {
        return object instanceof DBPNamedObject named ? CommonUtils.notEmpty(named.getName()) : "";
    }

    /**
     * Columns of a table have names of their own; its keys and indexes share theirs.
     */
    private static boolean isInSameNamespace(@NotNull DBPObject first, @NotNull DBPObject second) {
        return first instanceof DBSObject one && second instanceof DBSObject other && one.getParentObject() == other.getParentObject()
            && first instanceof DBSEntityAttribute == second instanceof DBSEntityAttribute;
    }

    private static boolean isSameName(@NotNull DBPObject object, @NotNull String first, @NotNull String second) {
        if (first.equals(second)) {
            return true;
        }
        SQLDialect dialect = SQLUtils.getDialectFromObject(object);
        return first.equalsIgnoreCase(second)
            && (dialect.useCaseInsensitiveNameLookup() || dialect.storesUnquotedCase() == DBPIdentifierCase.MIXED);
    }

    private static boolean isBelow(@NotNull DBPObject object, @NotNull DBPObject parent) {
        DBSObject current = object instanceof DBSObject child ? child.getParentObject() : null;
        while (current != null && current != parent) {
            current = current.getParentObject();
        }
        return current != null;
    }
}
