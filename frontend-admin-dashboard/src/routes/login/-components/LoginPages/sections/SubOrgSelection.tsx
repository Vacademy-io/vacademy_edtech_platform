import { useState, useEffect } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { MyButton } from '@/components/design-system/button';
import { SignInFrame } from '../layout/sign-in-frame';
import { ChoiceList, OtherWays, QuietLink, Working } from '../ui/sign-in-parts';
import { toast } from 'sonner';
import {
    getFacultyAccessData,
    setSelectedSubOrgId,
} from '@/lib/auth/facultyAccessUtils';
import type { SubOrgAccess } from '@/types/faculty-access';
import { BASE_URL } from '@/constants/urls';
import { useTranslation } from 'react-i18next';

interface SubOrgSelectionProps {
    onSubOrgSelect: (subOrgId: string) => void;
}

const getLogoUrl = (fileId?: string) => {
    if (!fileId) return null;
    return `${BASE_URL}/media-service/public/get-public-url?fileId=${fileId}`;
};

export function SubOrgSelection({ onSubOrgSelect }: SubOrgSelectionProps) {
    const { t } = useTranslation('loginSubOrgSelection');
    const [subOrgs, setSubOrgs] = useState<SubOrgAccess[]>([]);
    const [selectedSubOrg, setSelectedSubOrg] = useState<string>('');
    const [isLoading, setIsLoading] = useState(true);
    const navigate = useNavigate();

    useEffect(() => {
        const initializeSubOrgs = () => {
            const facultyData = getFacultyAccessData();
            if (!facultyData || !facultyData.subOrgs || facultyData.subOrgs.length === 0) {
                toast.error(t('noSubOrgsFound'));
                navigate({ to: '/login' });
                return;
            }

            setSubOrgs(facultyData.subOrgs);
            setIsLoading(false);

            // If only one sub-org, auto-select it
            if (facultyData.subOrgs.length === 1 && facultyData.subOrgs[0]) {
                const subOrgId = facultyData.subOrgs[0].subOrgId;
                setSelectedSubOrg(subOrgId);
                setSelectedSubOrgId(subOrgId);
                onSubOrgSelect(subOrgId);
            }
        };

        initializeSubOrgs();
    }, [navigate, onSubOrgSelect]);

    const handleSubOrgSelect = (subOrgId: string) => {
        setSelectedSubOrg(subOrgId);
    };

    const handleContinue = () => {
        if (!selectedSubOrg) {
            toast.error(t('pleaseSelectASubOrg'));
            return;
        }

        setSelectedSubOrgId(selectedSubOrg);
        onSubOrgSelect(selectedSubOrg);
    };

    if (isLoading) {
        return (
            <SignInFrame languages>
                <p className="flex items-center justify-center gap-2 text-body text-neutral-600">
                    <Working>{t('loadingSubOrgs')}</Working>
                </p>
            </SignInFrame>
        );
    }

    return (
        <SignInFrame
            languages
            title={t('selectSubOrg')}
            subtitle={t('pleaseChooseSubOrgToAccess')}
        >
            <ChoiceList
                label={t('availableSubOrgs')}
                choices={subOrgs.map((subOrg) => ({
                    id: subOrg.subOrgId,
                    name:
                        subOrg.subOrgName || t('subOrgFallbackName', { subOrgId: subOrg.subOrgId }),
                    detail: t('idLabel', { idPrefix: subOrg.subOrgId.slice(0, 8) }),
                    logo: getLogoUrl(subOrg.instituteLogoFileId),
                }))}
                value={selectedSubOrg}
                onChange={handleSubOrgSelect}
                searchLabel={t('searchByName')}
                noMatch={t('noMatch')}
            />
            <div className="flex flex-col gap-3">
                <MyButton
                    type="button"
                    scale="large"
                    buttonType="primary"
                    layoutVariant="default"
                    onClick={handleContinue}
                    disabled={!selectedSubOrg}
                    className="h-10 w-full"
                >
                    {t('continueToPortal')}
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
