import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { PRIVATE_MEDIA_SIGN } from '@/constants/urls';
import { createPrivateMediaSigner, type PrivateMediaSignItem } from './private-media';

export {
    isPrivateMediaUrl,
    privateMediaUrlsInHtml,
    replacePrivateMediaUrlsInHtml,
} from './private-media';

const signer = createPrivateMediaSigner(async (urls) => {
    const res = await authenticatedAxiosInstance.post<{ items?: PrivateMediaSignItem[] }>(
        PRIVATE_MEDIA_SIGN,
        { urls }
    );
    return res.data?.items ?? [];
});

/** A viewable link: signed when it points at the private bucket, else unchanged. */
export const signPrivateMediaUrl = (url: string): Promise<string> => signer.sign(url);
