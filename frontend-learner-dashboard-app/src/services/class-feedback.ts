import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { BASE_URL } from "@/constants/urls";
import type { ClassFeedbackItem } from "@/components/class-feedback/ClassFeedbackList";

/** The feedback tutors left visible for the logged-in learner, newest first. */
export async function fetchMyClassFeedback(instituteId: string): Promise<ClassFeedbackItem[]> {
  const { data } = await authenticatedAxiosInstance.get<ClassFeedbackItem[]>(
    `${BASE_URL}/admin-core-service/live-class-feedback/v1/learner/mine`,
    { params: { instituteId } },
  );
  return data ?? [];
}
