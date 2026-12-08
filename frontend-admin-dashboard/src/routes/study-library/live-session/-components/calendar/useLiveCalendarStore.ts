import { create } from 'zustand';

/**
 * Kept outside the component so that opening a class and pressing back returns to
 * the same month and filters.
 */
interface LiveCalendarState {
    month: Date;
    courseId: string;
    batchId: string;
    setMonth: (month: Date) => void;
    /** Changing the course clears the batch, which may belong to another course. */
    setCourseId: (courseId: string) => void;
    setBatchId: (batchId: string) => void;
}

export const useLiveCalendarStore = create<LiveCalendarState>((set) => ({
    month: new Date(),
    courseId: '',
    batchId: '',
    setMonth: (month) => set({ month }),
    setCourseId: (courseId) => set({ courseId, batchId: '' }),
    setBatchId: (batchId) => set({ batchId }),
}));
