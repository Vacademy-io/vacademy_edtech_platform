import { useQuery } from "@tanstack/react-query";
import { currentInstituteId, fetchAvailableSurveys } from "@/services/survey";

/**
 * Surveys open to the signed-in user. One query shared by the surveys page, the
 * sidebar tab and the dashboard widget; submitting a survey invalidates it.
 */
export function useMySurveys() {
  return useQuery({
    queryKey: ["my-surveys"],
    queryFn: async () => fetchAvailableSurveys(await currentInstituteId()),
    staleTime: 60_000,
    retry: false,
  });
}
