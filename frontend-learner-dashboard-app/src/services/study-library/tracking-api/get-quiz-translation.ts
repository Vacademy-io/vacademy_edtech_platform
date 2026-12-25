import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { QUIZ_TRANSLATION } from "@/constants/urls";
import {
  parseQuizTranslation,
  type QuizTranslation,
} from "@/components/common/study-library/level-material/subject-material/module-material/chapter-material/slide-material/quiz-translation";

/** The side-by-side translation of a course quiz; "no translation" when it has none. */
export const fetchQuizTranslation = async (
  slideId: string,
  packageSessionId?: string
): Promise<QuizTranslation> => {
  const response = await authenticatedAxiosInstance.get(QUIZ_TRANSLATION, {
    params: { slideId, packageSessionId: packageSessionId || undefined },
  });
  return parseQuizTranslation(response.data);
};
