import axios from 'axios';
import { BASE_URL } from '@/constants/urls';

/**
 * Lead-list OTP: send a code to an email / phone and check it. The list's saved
 * setting decides the sender and template on the server, so the caller only says
 * which list, which channel and which value.
 */

const VERIFICATION_BASE = `${BASE_URL}/admin-core-service/open/v1/audience/verification`;

export type VerificationChannel = 'EMAIL' | 'PHONE';
export type VerificationEntry = 'FORM' | 'STAFF';

const messageOf = (error: unknown, fallback: string) => {
    if (axios.isAxiosError(error)) {
        const data = error.response?.data as
            | { message?: string; ex?: string; error?: string }
            | string
            | undefined;
        if (typeof data === 'string' && data.trim() && data.length < 200) return data;
        if (data && typeof data === 'object') return data.message || data.ex || data.error || fallback;
    }
    return fallback;
};

export const sendContactCode = async (args: {
    instituteId: string;
    audienceId: string;
    channel: VerificationChannel;
    entry: VerificationEntry;
    value: string;
    name?: string;
}): Promise<{ sentFrom?: string; message?: string }> => {
    try {
        const { data } = await axios.post(`${VERIFICATION_BASE}/send`, {
            institute_id: args.instituteId,
            audience_id: args.audienceId,
            channel: args.channel,
            entry: args.entry,
            value: args.value,
            name: args.name,
        });
        return { sentFrom: data?.sent_from, message: data?.message };
    } catch (error) {
        throw new Error(messageOf(error, "Couldn't send the code. Please check and try again."));
    }
};

/** A wrong code is an answer (verified: false), not an error. */
export const checkContactCode = async (args: {
    instituteId: string;
    audienceId: string;
    channel: VerificationChannel;
    value: string;
    otp: string;
}): Promise<{ verified: boolean; message?: string }> => {
    try {
        const { data } = await axios.post(`${VERIFICATION_BASE}/verify`, {
            institute_id: args.instituteId,
            audience_id: args.audienceId,
            channel: args.channel,
            value: args.value,
            otp: args.otp,
        });
        return { verified: data?.verified === true, message: data?.message };
    } catch (error) {
        throw new Error(messageOf(error, "Couldn't check the code. Please try again."));
    }
};
