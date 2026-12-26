import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { SURVEY_BASE } from '@/constants/urls';
import type {
    Survey,
    SurveyResults,
    SurveyRow,
    SurveyStatus,
} from '../-types/survey-types';

export const listSurveys = async (instituteId: string): Promise<SurveyRow[]> => {
    const { data } = await authenticatedAxiosInstance.get<SurveyRow[]>(`${SURVEY_BASE}/list`, {
        params: { instituteId },
    });
    return data ?? [];
};

export const getSurvey = async (instituteId: string, surveyId: string): Promise<Survey> => {
    const { data } = await authenticatedAxiosInstance.get<Survey>(
        `${SURVEY_BASE}/${encodeURIComponent(surveyId)}`,
        { params: { instituteId } }
    );
    return data;
};

export const createSurvey = async (instituteId: string, body: Survey): Promise<Survey> => {
    const { data } = await authenticatedAxiosInstance.post<Survey>(`${SURVEY_BASE}/create`, body, {
        params: { instituteId },
    });
    return data;
};

export const updateSurvey = async (
    instituteId: string,
    surveyId: string,
    body: Survey
): Promise<Survey> => {
    const { data } = await authenticatedAxiosInstance.put<Survey>(
        `${SURVEY_BASE}/${encodeURIComponent(surveyId)}`,
        body,
        { params: { instituteId } }
    );
    return data;
};

export const setSurveyStatus = async (
    instituteId: string,
    surveyId: string,
    status: SurveyStatus
): Promise<Survey> => {
    const { data } = await authenticatedAxiosInstance.post<Survey>(
        `${SURVEY_BASE}/${encodeURIComponent(surveyId)}/status`,
        { status },
        { params: { instituteId } }
    );
    return data;
};

export const deleteSurvey = async (instituteId: string, surveyId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${SURVEY_BASE}/${encodeURIComponent(surveyId)}`, {
        params: { instituteId },
    });
};

export const getSurveyResults = async (
    instituteId: string,
    surveyId: string
): Promise<SurveyResults> => {
    const { data } = await authenticatedAxiosInstance.get<SurveyResults>(
        `${SURVEY_BASE}/${encodeURIComponent(surveyId)}/results`,
        { params: { instituteId } }
    );
    return data;
};

/** The responses as a CSV file the browser saves. */
export const downloadSurveyCsv = async (
    instituteId: string,
    surveyId: string,
    fileName: string
): Promise<void> => {
    const { data } = await authenticatedAxiosInstance.get<Blob>(
        `${SURVEY_BASE}/${encodeURIComponent(surveyId)}/export`,
        { params: { instituteId }, responseType: 'blob' }
    );
    const url = URL.createObjectURL(data);
    const a = document.createElement('a');
    a.href = url;
    a.download = fileName;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
};
