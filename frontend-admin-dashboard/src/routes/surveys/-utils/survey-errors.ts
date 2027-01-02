import { isAxiosError } from 'axios';

/** The server's own sentence for a failed request ("A survey needs a title."), else `fallback`. */
export const surveyErrorMessage = (error: unknown, fallback: string): string => {
    if (isAxiosError<{ ex?: string; message?: string }>(error)) {
        const data = error.response?.data;
        if (data && typeof data === 'object') {
            return data.ex || data.message || fallback;
        }
    }
    return fallback;
};
