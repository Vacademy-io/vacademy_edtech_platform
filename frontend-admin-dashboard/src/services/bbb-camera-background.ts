import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BBB_CAMERA_BACKGROUND } from '@/constants/urls';

/** The institute's fixed camera background for Vacademy Meet classes. */
export interface CameraBackground {
    enabled: boolean;
    image_url: string | null;
    version: number | null;
}

export const CAMERA_BACKGROUND_QUERY_KEY = ['bbb-camera-background'];

export const getCameraBackground = async (instituteId: string): Promise<CameraBackground> =>
    (await authenticatedAxiosInstance.get<CameraBackground>(BBB_CAMERA_BACKGROUND, { params: { instituteId } }))
        .data;

export const uploadCameraBackground = async (
    instituteId: string,
    file: File
): Promise<CameraBackground> => {
    const body = new FormData();
    body.append('file', file);
    return (
        await authenticatedAxiosInstance.post<CameraBackground>(BBB_CAMERA_BACKGROUND, body, {
            params: { instituteId },
            headers: { 'Content-Type': 'multipart/form-data' },
        })
    ).data;
};

export const removeCameraBackground = async (instituteId: string): Promise<CameraBackground> =>
    (await authenticatedAxiosInstance.delete<CameraBackground>(BBB_CAMERA_BACKGROUND, { params: { instituteId } }))
        .data;
