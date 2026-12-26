import { GET_SIGNED_URL_PUBLIC, SIGNUP_URL } from '@/constants/urls';
import { isNullOrEmptyOrUndefined } from '@/lib/utils';
import { TokenKey } from '@/constants/auth/tokens';
import { getTokenFromCookie, isTokenExpired } from '@/lib/auth/sessionUtility';
import axios from 'axios';
import { convertedSignupData } from '../-utils/helper';
import {
    FormValuesStep1Signup,
    OrganizationDetailsSignupStep1Values,
} from '../onboarding/-components/Step3AddOrgDetails';
import i18n from '@/i18n';

const NAMESPACE = 'signupServices';

/** The public sign-up form's id, sent with its signed-out uploads. */
export const SIGNUP_FORM_ID = 'institute-signup';

/**
 * Upload through media-service POST /public/get-signed-url.
 *
 * A signed-out form passes its `formId` so the upload link is tied to that form.
 * Staff screens pass none and send their sign-in instead.
 */
export const UploadFileInS3Public = async (
    file: File,
    setIsUploadingFile: React.Dispatch<React.SetStateAction<boolean>> = () => false,
    source?: string,
    sourceId?: string,
    formId?: string
) => {
    setIsUploadingFile(true);
    const effectiveSource = source || 'FLOOR_DOCUMENTS';
    const effectiveSourceId = sourceId || 'STUDENTS';

    try {
        if (isNullOrEmptyOrUndefined(file)) {
            throw new Error(i18n.t(`${NAMESPACE}:invalidFile`));
        }

        if (file) {
            const signedURLData = await getSignedURLPublic(
                file.name.toLowerCase().replace(/\s+/g, '_'),
                file.type,
                effectiveSource,
                effectiveSourceId,
                formId
            );

            await axios({
                method: 'PUT',
                url: signedURLData.url,
                data: file,
                headers: {
                    // S3 stores whatever Content-Type the PUT sends. Without
                    // this, axios uses its PUT default
                    // (application/x-www-form-urlencoded), so the file is stored
                    // with the wrong type — e.g. an institute logo then fails to
                    // render in social/link previews. Use the file's real MIME
                    // type (same value passed to getSignedURLPublic above).
                    'Content-Type': file.type || 'application/octet-stream',
                },
            });

            setIsUploadingFile(false);
            return signedURLData.id;
        }
    } catch (error) {
        console.error(error);
        setIsUploadingFile(false);
        throw error;
    }
};

/** The current sign-in, when there is one that has not expired. */
const liveSignInHeaders = (): Record<string, string> => {
    const token = getTokenFromCookie(TokenKey.accessToken);
    return token && !isTokenExpired(token) ? { Authorization: `Bearer ${token}` } : {};
};

export const getSignedURLPublic = async (
    file_name: string,
    file_type: string,
    source: string,
    source_id: string,
    form_id?: string
) => {
    const requestBody = {
        file_name,
        file_type,
        source,
        source_id,
        ...(form_id ? { form_id } : {}),
    };
    // A form page names its form; a staff screen sends its sign-in instead.
    const response = await axios.post(GET_SIGNED_URL_PUBLIC, requestBody, {
        headers: form_id ? {} : liveSignInHeaders(),
    });
    return response.data;
};

// ✅ Updated to accept signupData and pass it to the converter
export const handleSignupInstitute = async ({
    searchParams,
    formData,
    formDataOrg,
    signupData,
}: {
    searchParams: Record<string, boolean>;
    formData: FormValuesStep1Signup;
    formDataOrg: OrganizationDetailsSignupStep1Values;
    signupData?: Record<string, any>;
}) => {
    const convertedData = convertedSignupData({ searchParams, formData, formDataOrg, signupData });

    const response = await axios({
        method: 'POST',
        url: SIGNUP_URL,
        data: convertedData,
    });

    return response.data;
};
