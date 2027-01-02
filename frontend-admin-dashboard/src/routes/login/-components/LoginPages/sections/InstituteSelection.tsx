import { useState, useEffect } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { MyButton } from '@/components/design-system/button';
import { SignInFrame } from '../layout/sign-in-frame';
import { ChoiceList, OtherWays, QuietLink, Working } from '../ui/sign-in-parts';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { toast } from 'sonner';
import { amplitudeEvents, trackEvent } from '@/lib/amplitude';
import { fetchMultipleInstituteDetails, getInstituteName } from '@/lib/auth/instituteService';
import { InstituteDetailsType } from '@/schemas/student/student-list/institute-schema';
import { useTranslation } from 'react-i18next';

interface Institute {
    id: string;
    name: string;
    roles: string[];
    permissions: string[];
    details?: InstituteDetailsType | null;
}

interface InstituteSelectionProps {
    onInstituteSelect: (instituteId: string) => void;
}

export function InstituteSelection({ onInstituteSelect }: InstituteSelectionProps) {
    const { t } = useTranslation('loginInstituteSelection');
    const [institutes, setInstitutes] = useState<Institute[]>([]);
    const [selectedInstitute, setSelectedInstitute] = useState<string>('');
    const [isLoading, setIsLoading] = useState(true);
    const [isLoadingDetails, setIsLoadingDetails] = useState(false);
    const navigate = useNavigate();

    useEffect(() => {
        const initializeInstitutes = async () => {
            const accessToken = getTokenFromCookie(TokenKey.accessToken);
            if (!accessToken) {
                toast.error(t('noAccessTokenFound'));
                navigate({ to: '/login' });
                return;
            }

            const tokenData = getTokenDecodedData(accessToken);
            if (!tokenData || !tokenData.authorities) {
                toast.error(t('invalidTokenData'));
                navigate({ to: '/login' });
                return;
            }

            // Extract institutes from authorities
            const instituteList: Institute[] = Object.entries(tokenData.authorities).map(
                ([instituteId, authority]) => ({
                    id: instituteId,
                    name: t('instituteFallbackName', { idPrefix: instituteId.slice(0, 8) }), // Will be updated with real names
                    roles: authority.roles || [],
                    permissions: authority.permissions || [],
                })
            );

            // Filter out institutes where user is only a STUDENT
            const validInstitutes = instituteList.filter((institute) => {
                const roles = institute.roles;
                // If user only has STUDENT role, exclude the institute
                if (roles.length === 1 && roles[0] === 'STUDENT') return false;
                // Include institute if user has any role other than just STUDENT
                return true;
            });

            if (validInstitutes.length === 0) {
                toast.error(t('noInstituteAccess'));
                navigate({ to: '/login' });
                return;
            }

            if (validInstitutes.length === 1) {
                // Auto-select if only one institute
                const institute = validInstitutes[0];
                if (institute) {
                    const primaryRole = getPrimaryRole(institute.roles);
                    trackEvent('Institute Auto-Selected', {
                        institute_id: institute.id,
                        primary_role: primaryRole,
                        timestamp: new Date().toISOString(),
                    });
                    onInstituteSelect(institute.id);
                    return;
                }
            }

            // Set institutes first, then fetch details
            setInstitutes(validInstitutes);
            setIsLoading(false);

            // Fetch institute details for better display names
            await fetchInstituteDetails(validInstitutes);
        };

        initializeInstitutes();
    }, [navigate, onInstituteSelect]);

    const fetchInstituteDetails = async (instituteList: Institute[]) => {
        try {
            setIsLoadingDetails(true);

            const instituteIds = instituteList.map(institute => institute.id);
            const instituteDetails = await fetchMultipleInstituteDetails(instituteIds);

            // Update institute names with real names
            const updatedInstitutes = instituteList.map(institute => {
                const details = instituteDetails[institute.id];
                const newName = getInstituteName(details || null, institute.id);

                return {
                    ...institute,
                    name: newName,
                    details: details || null,
                };
            });

            setInstitutes(updatedInstitutes);
        } catch (error) {
            // Don't log errors as they're handled gracefully with fallback names
            // Keep the original institutes with fallback names
        } finally {
            setIsLoadingDetails(false);
        }
    };

    const getPrimaryRole = (roles: string[]): string => {
        // If ADMIN role is present, always return ADMIN
        if (roles.includes('ADMIN')) return 'ADMIN';

        // Find the first non-STUDENT role in the array
        const nonStudentRole = roles.find(role => role !== 'STUDENT');

        // Return the first non-STUDENT role, or UNKNOWN if only STUDENT roles exist
        return nonStudentRole || 'UNKNOWN';
    };

    const handleInstituteSelect = (instituteId: string) => {
        setSelectedInstitute(instituteId);
    };

    const handleContinue = () => {
        if (!selectedInstitute) {
            toast.error(t('pleaseSelectAnInstitute'));
            return;
        }

        const institute = institutes.find((inst) => inst.id === selectedInstitute);

        if (!institute) {
            toast.error(t('selectedInstituteNotFound'));
            return;
        }

        const primaryRole = getPrimaryRole(institute.roles);

        trackEvent('Institute Selected', {
            institute_id: selectedInstitute,
            primary_role: primaryRole,
            available_roles: institute.roles,
            timestamp: new Date().toISOString(),
        });

        onInstituteSelect(selectedInstitute);
    };

    if (isLoading) {
        return (
            <SignInFrame languages>
                <p className="flex items-center justify-center gap-2 text-body text-neutral-600">
                    <Working>{t('loadingInstitutes')}</Working>
                </p>
            </SignInFrame>
        );
    }

    return (
        <SignInFrame
            languages
            title={t('selectYourInstitute')}
            subtitle={t('chooseInstituteToAccess')}
        >
            <ChoiceList
                label={t('selectInstituteLabel')}
                choices={institutes.map((institute) => ({
                    id: institute.id,
                    name: institute.name,
                    detail: [institute.details?.city, institute.details?.state]
                        .filter(Boolean)
                        .join(', '),
                }))}
                value={selectedInstitute}
                onChange={handleInstituteSelect}
                searchLabel={t('searchByName')}
                noMatch={t('noMatch')}
            />
            {isLoadingDetails && (
                <p className="flex items-center gap-2 text-caption text-neutral-600">
                    <Working>{t('loadingInstituteDetails')}</Working>
                </p>
            )}
            <div className="flex flex-col gap-3">
                <MyButton
                    type="button"
                    scale="large"
                    className="h-10 w-full"
                    buttonType="primary"
                    layoutVariant="default"
                    onClick={() => {
                        handleContinue();
                    }}
                    disabled={!selectedInstitute}
                >
                    {t('continueToDashboard')}
                </MyButton>
                <OtherWays>
                    <QuietLink onClick={() => navigate({ to: '/login' })}>
                        {t('backToLogin')}
                    </QuietLink>
                </OtherWays>
            </div>
        </SignInFrame>
    );
}
