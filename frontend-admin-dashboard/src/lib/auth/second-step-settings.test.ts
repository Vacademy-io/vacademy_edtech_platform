import { beforeEach, describe, expect, it, vi } from 'vitest';

const axiosMock = vi.hoisted(() => ({
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
}));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: axiosMock }));
vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.test' }));
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));

import {
    confirmSecondStepAddress,
    confirmTotp,
    endInstituteSecondStepPause,
    forgetAllDevices,
    forgetDevice,
    getRememberedDevices,
    getSecondStepStatus,
    makeRecoveryCodes,
    pauseInstituteSecondStep,
    readSecondStepStatus,
    reasonIsValid,
    removeTotp,
    resetUserSecondStep,
    sendOwnCode,
    showSecondStepStaffTools,
    showSignInSecurity,
    startTotpSetup,
} from './second-step-settings';
import { SignInStepError } from './sign-in-step';

const SELF = 'https://api.test/auth-service/v1/second-step';
const STAFF = 'https://api.test/auth-service/super-admin/v1';

const refusal = (status: number, code?: string) =>
    Object.assign(new Error('refused'), { response: { status, data: { code, message: 'x' } } });

beforeEach(() => {
    Object.values(axiosMock).forEach((fn) => fn.mockReset());
});

describe('status', () => {
    const serverStatus = {
        mode: 'ENFORCE',
        applies: true,
        totp_enabled: true,
        recovery_codes_left: 7,
        remembered_devices: 2,
        methods: ['TOTP', 'EMAIL', 'RECOVERY'],
        email_hint: 'ad***@e***.com',
    };

    it('reads the server status', async () => {
        axiosMock.get.mockResolvedValue({ data: serverStatus });
        const status = await getSecondStepStatus();
        expect(axiosMock.get).toHaveBeenCalledWith(`${SELF}/status`);
        expect(status).toEqual({
            mode: 'ENFORCE',
            applies: true,
            totp_enabled: true,
            recovery_codes_left: 7,
            remembered_devices: 2,
            methods: ['TOTP', 'EMAIL', 'RECOVERY'],
            email_hint: 'ad***@e***.com',
            phone_hint: null,
            enforce_from: null,
            email_confirmed: false,
            phone_confirmed: false,
            email_takes_mail: true,
            reports_confirmation: false,
        });
    });

    it('takes only a literal false as an address that takes no mail', () => {
        const read = (email_takes_mail: unknown) =>
            readSecondStepStatus({ ...serverStatus, email_takes_mail }).email_takes_mail;
        expect(read(false)).toBe(false);
        expect([read(true), read(undefined), read(null), read('false'), read(0)]).toEqual([
            true,
            true,
            true,
            true,
            true,
        ]);
    });

    it('reads the start and the confirmed addresses', () => {
        const read = readSecondStepStatus({
            ...serverStatus,
            enforce_from: '2026-12-31T18:30:00Z',
            email_confirmed: true,
            phone_confirmed: false,
        });
        expect(read.enforce_from).toBe('2026-12-31T18:30:00Z');
        expect(read.email_confirmed).toBe(true);
        expect(read.phone_confirmed).toBe(false);
        expect(read.reports_confirmation).toBe(true);
    });

    it.each(['soon', '', 20261231, null, {}])('reads %j as no start', (enforce_from) => {
        expect(readSecondStepStatus({ ...serverStatus, enforce_from }).enforce_from).toBeNull();
    });

    it('takes only a literal true as confirmed', () => {
        const read = readSecondStepStatus({
            ...serverStatus,
            email_confirmed: 'true',
            phone_confirmed: 1,
        });
        expect(read.email_confirmed).toBe(false);
        expect(read.phone_confirmed).toBe(false);
        expect(read.reports_confirmation).toBe(false);
    });

    it('reads anything unexpected as off', () => {
        expect(readSecondStepStatus(null).mode).toBe('OFF');
        expect(readSecondStepStatus({ mode: 'MAYBE', applies: true }).mode).toBe('OFF');
    });

    it('shows the profile panel only when on and for staff', () => {
        const on = readSecondStepStatus(serverStatus);
        expect(showSignInSecurity(on)).toBe(true);
        expect(showSignInSecurity({ ...on, mode: 'LOG' })).toBe(true);
        expect(showSignInSecurity({ ...on, mode: 'OFF' })).toBe(false);
        expect(showSignInSecurity({ ...on, applies: false })).toBe(false);
        expect(showSignInSecurity(undefined)).toBe(false);
    });

    it('shows the staff tools only when on', () => {
        const on = readSecondStepStatus(serverStatus);
        expect(showSecondStepStaffTools(on)).toBe(true);
        expect(showSecondStepStaffTools({ ...on, applies: false })).toBe(true);
        expect(showSecondStepStaffTools({ ...on, mode: 'OFF' })).toBe(false);
        expect(showSecondStepStaffTools(undefined)).toBe(false);
    });
});

describe('own settings', () => {
    it('lists remembered devices from their own route', async () => {
        axiosMock.get.mockResolvedValue({
            data: [
                {
                    id: 'd1',
                    label: 'Chrome on Windows',
                    created_at: '2026-12-01T10:00:00Z',
                    expires_at: '2026-12-31T10:00:00Z',
                    last_used_at: null,
                },
            ],
        });
        expect(await getRememberedDevices()).toEqual([
            {
                id: 'd1',
                label: 'Chrome on Windows',
                created_at: '2026-12-01T10:00:00Z',
                expires_at: '2026-12-31T10:00:00Z',
                last_used_at: null,
            },
        ]);
        expect(axiosMock.get).toHaveBeenCalledWith(`${SELF}/devices`);
    });

    it('asks for an own code with channel and institute', async () => {
        axiosMock.post.mockResolvedValue({ data: { sent: true, channel: 'WHATSAPP' } });
        expect(await sendOwnCode('WHATSAPP', 'inst-1')).toEqual({
            sent: true,
            channel: 'WHATSAPP',
        });
        expect(axiosMock.post).toHaveBeenCalledWith(`${SELF}/code`, {
            channel: 'WHATSAPP',
            institute_id: 'inst-1',
        });
    });

    it('starts the authenticator set-up with a fresh code', async () => {
        axiosMock.post.mockResolvedValue({
            data: { secret: 'ABC', otpauth_uri: 'otpauth://totp/x?secret=ABC', expires_in: 600 },
        });
        const setup = await startTotpSetup({ method: 'EMAIL', code: '123456' });
        expect(axiosMock.post).toHaveBeenCalledWith(`${SELF}/totp/setup`, {
            method: 'EMAIL',
            code: '123456',
        });
        expect(setup).toEqual({
            secret: 'ABC',
            otpauth_uri: 'otpauth://totp/x?secret=ABC',
            expires_in: 600,
        });
    });

    it('confirms the app and passes on first recovery codes', async () => {
        axiosMock.post.mockResolvedValue({
            data: { totp_enabled: true, recovery_codes: ['aaaaa-bbbbb'] },
        });
        expect(await confirmTotp('654321')).toEqual({
            totp_enabled: true,
            recovery_codes: ['aaaaa-bbbbb'],
        });
        expect(axiosMock.post).toHaveBeenCalledWith(`${SELF}/totp/confirm`, { code: '654321' });
    });

    it('removes the app with the proof in the body', async () => {
        axiosMock.delete.mockResolvedValue({ data: { totp_enabled: false } });
        await removeTotp({ method: 'TOTP', code: '111111' });
        expect(axiosMock.delete).toHaveBeenCalledWith(`${SELF}/totp`, {
            data: { method: 'TOTP', code: '111111' },
        });
    });

    it('makes recovery codes with a proof and reads recovery_codes', async () => {
        axiosMock.post.mockResolvedValue({ data: { recovery_codes: ['a', 'b'] } });
        expect(await makeRecoveryCodes({ method: 'RECOVERY', code: 'abcde-fghij' })).toEqual([
            'a',
            'b',
        ]);
        expect(axiosMock.post).toHaveBeenCalledWith(`${SELF}/recovery-codes`, {
            method: 'RECOVERY',
            code: 'abcde-fghij',
        });
    });

    it('reads a refused proof by its code', async () => {
        axiosMock.post.mockRejectedValue(refusal(401, 'SIGN_IN_STEP_FRESH_CODE_REQUIRED'));
        const failure = await makeRecoveryCodes({ method: 'EMAIL', code: '1' }).catch((e) => e);
        expect(failure).toBeInstanceOf(SignInStepError);
        expect(failure.kind).toBe('FRESH_CODE_REQUIRED');
    });

    it('forgets one device or all of them', async () => {
        axiosMock.delete.mockResolvedValue({ data: { forgotten: 1 } });
        expect(await forgetDevice('d/1')).toBe(1);
        expect(axiosMock.delete).toHaveBeenLastCalledWith(`${SELF}/devices/d%2F1`);
        axiosMock.delete.mockResolvedValue({ data: { forgotten: 3 } });
        expect(await forgetAllDevices()).toBe(3);
        expect(axiosMock.delete).toHaveBeenLastCalledWith(`${SELF}/devices`);
    });
});

describe('platform staff', () => {
    it('resets a person with a reason', async () => {
        axiosMock.post.mockResolvedValue({ data: { user_id: 'u1', devices_forgotten: 2 } });
        expect(await resetUserSecondStep('u1', 'Lost phone, asked by email')).toEqual({
            user_id: 'u1',
            devices_forgotten: 2,
        });
        expect(axiosMock.post).toHaveBeenCalledWith(`${STAFF}/users/u1/second-step/reset`, {
            reason: 'Lost phone, asked by email',
        });
    });

    it('pauses an institute with until and reason', async () => {
        axiosMock.put.mockResolvedValue({
            data: { institute_id: 'i1', paused_until: '2026-12-19T10:00:00Z' },
        });
        const until = new Date('2026-12-19T10:00:00Z');
        expect(await pauseInstituteSecondStep('i1', until, 'Mail outage')).toEqual({
            institute_id: 'i1',
            paused_until: '2026-12-19T10:00:00Z',
        });
        expect(axiosMock.put).toHaveBeenCalledWith(`${STAFF}/institutes/i1/second-step-pause`, {
            until: '2026-12-19T10:00:00.000Z',
            reason: 'Mail outage',
        });
    });

    it('ends a pause and says whether there was one', async () => {
        axiosMock.delete.mockResolvedValue({ data: { institute_id: 'i1', was_paused: false } });
        expect(await endInstituteSecondStepPause('i1', '')).toEqual({
            institute_id: 'i1',
            was_paused: false,
        });
        expect(axiosMock.delete).toHaveBeenCalledWith(`${STAFF}/institutes/i1/second-step-pause`, {
            data: {},
        });
    });

    it('needs a reason of 5 to 500 characters', () => {
        expect(reasonIsValid('   ab  ')).toBe(false);
        expect(reasonIsValid('lost phone')).toBe(true);
        expect(reasonIsValid('x'.repeat(501))).toBe(false);
    });
});

describe('confirming an address', () => {
    it('sends the method and the code', async () => {
        axiosMock.post.mockResolvedValue({ data: { confirmed: true, method: 'EMAIL' } });
        await expect(confirmSecondStepAddress('EMAIL', '123456')).resolves.toEqual({
            confirmed: true,
            method: 'EMAIL',
        });
        expect(axiosMock.post).toHaveBeenCalledWith(`${SELF}/confirm`, {
            method: 'EMAIL',
            code: '123456',
        });
    });

    it('turns a refusal into its kind', async () => {
        axiosMock.post.mockRejectedValue(refusal(401, 'SIGN_IN_STEP_WRONG_CODE'));
        await expect(confirmSecondStepAddress('EMAIL', '000000')).rejects.toMatchObject({
            kind: 'WRONG_CODE',
        });
    });
});
