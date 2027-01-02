package vacademy.io.admin_core_service.features.intake.service;

import vacademy.io.admin_core_service.features.intake.entity.LeadListIntake;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Which intake and programmes a lead gets. Pure logic: nothing here may stop a lead from being saved. */
record InterestDecision(String intakeId, List<String> programmeIds, boolean chosen) {

    /** Staff may name any live intake of the institute; offered = that intake's programmes. */
    static InterestDecision byStaff(String intakeId, Set<String> offered, List<String> picked) {
        return new InterestDecision(intakeId, keep(picked, offered, Integer.MAX_VALUE), true);
    }

    /** A visitor may only pick from what their list offers; anything else is dropped. offered is in display order. */
    static InterestDecision forList(LeadListIntake list, Set<String> offered, List<String> picked) {
        List<String> own = list.programmeIdList();
        Set<String> onList = own.isEmpty() ? offered : new LinkedHashSet<>(keep(own, offered, Integer.MAX_VALUE));
        if (!list.isAskVisitor()) {
            return new InterestDecision(list.getIntakeId(), own.isEmpty() ? List.of() : List.copyOf(onList), false);
        }
        List<String> kept = keep(picked, onList, Math.max(1, list.getMaxChoices()));
        // With one programme on the form there was nothing to choose between.
        if (kept.isEmpty() && onList.size() == 1) kept = List.copyOf(onList);
        return new InterestDecision(list.getIntakeId(), kept, picked != null && !kept.isEmpty());
    }

    private static List<String> keep(List<String> picked, Set<String> offered, int max) {
        if (picked == null) return List.of();
        return picked.stream().filter(offered::contains).distinct().limit(max).toList();
    }
}
