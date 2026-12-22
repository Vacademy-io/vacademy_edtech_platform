import { PrivacyScreen } from '@capacitor-community/privacy-screen';
import { effectiveRoleKey, normalizeRoleKey } from '@/constants/slide-download-permission';
import { getFlavor } from '@/native/flavor';
import { isAndroid, isNative } from '@/native/platform';

/**
 * Screenshot / screen-recording block, per role (Settings → Content Protection).
 * Stored under SCREEN_CAPTURE_PROTECTION_SETTING as
 *   { version: 1, roles: { LEARNER: { enabled, mobile, desktop, web }, ... } }
 * No entry (or enabled !== true) = captures allowed: the default is OFF.
 * The learner app reads the same blob (frontend-learner-dashboard-app/src/lib/screen-capture-protection.ts).
 */
export const SCREEN_CAPTURE_PROTECTION_SETTING_KEY = 'SCREEN_CAPTURE_PROTECTION_SETTING';
export const SCREEN_CAPTURE_PROTECTION_QUERY_KEY = 'screen-capture-protection';

export type CaptureSurface = 'mobile' | 'desktop' | 'web';
export const CAPTURE_SURFACES: CaptureSurface[] = ['mobile', 'desktop', 'web'];

export interface CaptureRoleRule {
    enabled?: boolean;
    mobile?: boolean;
    desktop?: boolean;
    web?: boolean;
}

export interface ScreenCaptureProtectionData {
    version?: number;
    roles?: Record<string, CaptureRoleRule>;
}

/** The admin dashboard runs as a web app or as the Android / iOS admin app (no desktop shell). */
export function currentCaptureSurface(): CaptureSurface {
    return isNative() ? 'mobile' : 'web';
}

function ruleBlocks(rule: CaptureRoleRule | undefined, surface: CaptureSurface): boolean {
    return !!rule && rule.enabled === true && rule[surface] !== false;
}

/** Highest role wins (ADMIN > TEACHER > LEARNER); custom-role-only users: any role that blocks. */
export function isCaptureBlocked(
    data: ScreenCaptureProtectionData | null | undefined,
    roleNames: string[],
    surface: CaptureSurface
): boolean {
    const roles = data?.roles;
    if (!roles || typeof roles !== 'object') return false;
    const canonical = roleNames.map(normalizeRoleKey).filter(Boolean);
    const effective = effectiveRoleKey(canonical);
    if (effective) return ruleBlocks(roles[effective], surface);
    return canonical.some((r) => ruleBlocks(roles[r], surface));
}

/**
 * Native admin app. Android only: FLAG_SECURE via PrivacyScreen. The iOS admin app is built with
 * preventScreenshots:false (capacitor.config.ts), so the plugin cannot block captures there, and
 * disabling it would only drop the app-switcher cover. Classroom-panel flavours never get
 * FLAG_SECURE (it blocks casting and annotate overlays).
 */
export async function applyNativeCaptureBlock(blocked: boolean): Promise<void> {
    if (!isNative() || !isAndroid() || getFlavor().privacyScreen === false) return;
    try {
        if (blocked) await PrivacyScreen.enable();
        else await PrivacyScreen.disable();
    } catch {
        // Plugin unavailable on this build.
    }
}
