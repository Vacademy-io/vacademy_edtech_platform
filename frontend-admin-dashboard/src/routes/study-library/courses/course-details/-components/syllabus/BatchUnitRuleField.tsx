import { useMemo } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import {
    fetchCourseSyllabi,
    fetchSyllabus,
    syllabusKeys,
    useSyllabusTrackingGate,
    type UnitNode,
} from '@/services/syllabus-tracking';
import type { BatchUnitCompleteParams } from '@/types/course-settings';

/**
 * The "When the batch completes a unit" unlock rule: pick a syllabus unit of this course.
 * Each learner sees the item once their own batch has taught every portion of the unit;
 * it stays open after that even if a mark is undone.
 */

/** Whether the rule can be offered: syllabus tracking is on for the institute. */
export const useBatchUnitRuleAvailable = () => useSyllabusTrackingGate().enabled;

interface UnitOption {
    id: string;
    label: string;
    title: string;
}

function flatten(units: UnitNode[], prefix: string[], out: UnitOption[]) {
    for (const u of units) {
        if (!u.id) continue;
        const path = [...prefix, u.title];
        out.push({ id: u.id, label: path.join(' › '), title: u.title });
        flatten(u.children ?? [], path, out);
    }
}

export function BatchUnitRuleField({
    packageId,
    value,
    onChange,
}: {
    packageId: string | null;
    value: BatchUnitCompleteParams;
    onChange: (params: BatchUnitCompleteParams) => void;
}) {
    const course = useQuery({
        queryKey: syllabusKeys.course(packageId ?? ''),
        queryFn: () => fetchCourseSyllabi(packageId ?? ''),
        enabled: !!packageId,
    });
    const syllabi = useMemo(
        () =>
            (course.data?.levels ?? [])
                .filter((l) => l.syllabus)
                .map((l) => ({ id: l.syllabus!.id, level: l.level_name })),
        [course.data]
    );
    const trees = useQueries({
        queries: syllabi.map((s) => ({
            queryKey: syllabusKeys.syllabus(s.id),
            queryFn: () => fetchSyllabus(s.id),
        })),
    });
    const loading = course.isLoading || trees.some((t) => t.isLoading);
    const failed = course.isError || trees.some((t) => t.isError);
    const options = useMemo(() => {
        const out: UnitOption[] = [];
        trees.forEach((t, i) => {
            if (!t.data) return;
            const level = syllabi[i]?.level;
            flatten(t.data.units, syllabi.length > 1 && level ? [level] : [], out);
        });
        return out;
    }, [trees, syllabi]);

    const missing = !!value.unit_id && !loading && !options.some((o) => o.id === value.unit_id);

    return (
        <div className="space-y-2">
            <Label>Unit the batch must complete</Label>
            {loading ? (
                <div className="h-10 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />
            ) : failed ? (
                <p className="text-caption text-danger-700">The syllabus could not be loaded. Close and try again.</p>
            ) : options.length === 0 ? (
                <p className="text-caption text-neutral-600">
                    This course has no syllabus yet. Add one on the course&apos;s Syllabus tab first.
                </p>
            ) : (
                <Select
                    value={missing ? undefined : value.unit_id || undefined}
                    onValueChange={(id) => {
                        const o = options.find((x) => x.id === id);
                        onChange({ unit_id: id, unit_title: o?.title });
                    }}
                >
                    <SelectTrigger aria-label="Unit the batch must complete">
                        <SelectValue placeholder="Choose a unit" />
                    </SelectTrigger>
                    <SelectContent className="max-h-80">
                        {options.map((o) => (
                            <SelectItem key={o.id} value={o.id}>
                                {o.label}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
            )}
            {missing && (
                <p className="text-caption text-warning-700">
                    The unit chosen before ({value.unit_title || 'unknown'}) is no longer in the syllabus. Choose
                    another.
                </p>
            )}
            <p className="text-caption text-neutral-500">
                Each student sees this once their own batch has taught every portion of the unit. It stays open
                after that, even if a mark is undone.
            </p>
        </div>
    );
}
