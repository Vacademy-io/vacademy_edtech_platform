import axios from "axios";
import { queryOptions } from "@tanstack/react-query";
import { BASE_URL } from "@/constants/urls";

import type { IntakeChoices } from "../-utils/intake-choices";

export const intakeChoicesQuery = (instituteId: string, audienceId: string) =>
  queryOptions({
    queryKey: ["intake-choices", instituteId, audienceId],
    queryFn: async (): Promise<IntakeChoices> =>
      (
        await axios.get(
          `${BASE_URL}/admin-core-service/open/v1/intakes/choices/${instituteId}/${audienceId}`
        )
      ).data,
    staleTime: 5 * 60 * 1000,
    retry: 1,
  });
