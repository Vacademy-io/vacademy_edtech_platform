/** Departments of an institute (schools, faculties, wings) and the courses each holds. */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

export interface Department {
    id: string;
    name: string;
    code: string | null;
    /** The department it is part of, if any. */
    parent_id: string | null;
    course_ids: string[];
    /** The centre it collects its own fees as. Null = it only organises, or follows what it is part of. */
    centre_id: string | null;
    centre_name: string | null;
}

export interface SaveDepartment {
    name: string;
    code: string | null;
    parent_id: string | null;
    course_ids: string[];
    centre_id: string | null;
}

const BASE = `${BASE_URL}/admin-core-service/v1/departments`;

export const departmentsKey = (instituteId: string) => ['departments', instituteId];

export function useDepartments(instituteId: string | undefined) {
    return useQuery({
        queryKey: departmentsKey(instituteId ?? ''),
        queryFn: async (): Promise<Department[]> =>
            (await authenticatedAxiosInstance.get(BASE, { params: { instituteId } })).data,
        enabled: !!instituteId,
        staleTime: 60 * 1000,
    });
}

export const createDepartment = (instituteId: string, body: SaveDepartment) =>
    authenticatedAxiosInstance.post(BASE, body, { params: { instituteId } });
export const updateDepartment = (instituteId: string, id: string, body: SaveDepartment) =>
    authenticatedAxiosInstance.put(`${BASE}/${id}`, body, { params: { instituteId } });
export const archiveDepartment = (instituteId: string, id: string) =>
    authenticatedAxiosInstance.delete(`${BASE}/${id}`, { params: { instituteId } });

/**
 * Top-level departments first, each followed by what is part of it, with how deep it sits. A department
 * whose parent is gone (archived) is shown at the top rather than lost.
 */
export function departmentTree(
    list: Department[]
): Array<{ department: Department; depth: number }> {
    const ids = new Set(list.map((d) => d.id));
    const children = new Map<string, Department[]>();
    const tops: Department[] = [];
    for (const d of list) {
        if (d.parent_id && ids.has(d.parent_id) && d.parent_id !== d.id) {
            children.set(d.parent_id, [...(children.get(d.parent_id) ?? []), d]);
        } else {
            tops.push(d);
        }
    }
    const out: Array<{ department: Department; depth: number }> = [];
    const seen = new Set<string>();
    const walk = (d: Department, depth: number) => {
        if (seen.has(d.id)) return;
        seen.add(d.id);
        out.push({ department: d, depth });
        for (const child of children.get(d.id) ?? []) walk(child, depth + 1);
    };
    tops.forEach((d) => walk(d, 0));
    // Anything left only points at each other; show it instead of hiding it.
    list.forEach((d) => walk(d, 0));
    return out;
}

/** A department and everything under it: none of these can be what it is part of. */
export function withDescendants(list: Department[], id: string): Set<string> {
    const out = new Set<string>([id]);
    let grew = true;
    while (grew) {
        grew = false;
        for (const d of list) {
            if (d.parent_id && out.has(d.parent_id) && !out.has(d.id)) {
                out.add(d.id);
                grew = true;
            }
        }
    }
    return out;
}

/** The centre a department's fees go to: its own, or the nearest one above it. */
export function collectingCentre(list: Department[], department: Department): string | null {
    const byId = new Map(list.map((d) => [d.id, d]));
    let at: Department | undefined = department;
    for (let step = 0; at && step < 10; step++) {
        if (at.centre_name) return at.centre_name;
        at = at.parent_id ? byId.get(at.parent_id) : undefined;
    }
    return null;
}
