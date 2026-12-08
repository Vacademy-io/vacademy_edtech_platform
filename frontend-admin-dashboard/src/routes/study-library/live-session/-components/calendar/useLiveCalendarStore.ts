import { create } from 'zustand';

/**
 * Kept outside the component so that opening a class and pressing back returns to
 * the same month and filters.
 */
interface LiveCalendarState {
    month: Date;
    courseId: string;
    batchId: string;
    /** The name travels with the id, to stay readable in a month they have no class. */
    teacher: { value: string; label: string } | null;
    setMonth: (month: Date) => void;
    /** Changing the course clears the batch, which may belong to another course. */
    setCourseId: (courseId: string) => void;
    setBatchId: (batchId: string) => void;
    setTeacher: (teacher: LiveCalendarState['teacher']) => void;
}

export const useLiveCalendarStore = create<LiveCalendarState>((set) => ({
    month: new Date(),
    courseId: '',
    batchId: '',
    teacher: null,
    setMonth: (month) => set({ month }),
    setCourseId: (courseId) => set({ courseId, batchId: '' }),
    setBatchId: (batchId) => set({ batchId }),
    setTeacher: (teacher) => set({ teacher }),
}));
