import React, { useRef, useState } from 'react';
import { OrganizationOnboardingProps } from '..';
import { z } from 'zod';
import { FormProvider, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { FormControl, FormField, FormItem } from '@/components/ui/form';
import { MyInput } from '@/components/design-system/input';
import SelectField from '@/components/design-system/select-field';
import { InstituteType } from '@/constants/dummy-data';
import { MyButton } from '@/components/design-system/button';
import { Buildings, UploadSimple } from '@phosphor-icons/react';
import { FileUploadComponent } from '@/components/design-system/file-upload';
import { SIGNUP_FORM_ID, UploadFileInS3Public } from '../../-services/signup-services';
import useOrganizationStore from '../-zustand-store/step1OrganizationZustand';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';

const buildOrganizationSetupSchema = (t: TFunction) =>
    z.object({
        profilePictureUrl: z.string(),
        instituteProfilePic: z.union([z.string(), z.undefined()]),
        instituteName: z.string().min(1, t('schema.instituteNameRequired')),
        instituteType: z.string().min(1, t('schema.instituteTypeRequired')),
        instituteThemeCode: z.union([z.string(), z.undefined()]),
    });

type FormValues = z.infer<ReturnType<typeof buildOrganizationSetupSchema>>;

const Step1OrganizationSetup: React.FC<OrganizationOnboardingProps> = ({
    currentStep,
    handleCompleteCurrentStep,
    completedSteps,
}) => {
    const { t } = useTranslation('signupOnboardingStep1OrganizationSetup');
    const INSTITUTE_ID = getCurrentInstituteId();
    console.log(currentStep, completedSteps);
    const { formData, setFormData } = useOrganizationStore();
    const [isUploading, setIsUploading] = useState(false);
    const fileInputRef = useRef<HTMLInputElement>(null);
    const organizationSetupSchema = React.useMemo(() => buildOrganizationSetupSchema(t), [t]);
    const form = useForm<FormValues>({
        resolver: zodResolver(organizationSetupSchema),
        defaultValues: {
            profilePictureUrl: formData.profilePictureUrl || '',
            instituteProfilePic: formData.instituteProfilePic || undefined,
            instituteName: formData.instituteName || '',
            instituteType: formData.instituteType || '',
            instituteThemeCode: formData.instituteThemeCode ?? '',
        },
        mode: 'onChange',
    });
    const isValid = !!form.getValues('instituteName') && !!form.getValues('instituteType');
    form.watch();
    function onSubmit(values: FormValues) {
        handleCompleteCurrentStep();
        setFormData(values);
    }

    const handleFileSubmit = async (file: File) => {
        try {
            setIsUploading(true);
            // need to change soruce and soruceid and userId
            const fileId = await UploadFileInS3Public(
                file,
                setIsUploading,
                INSTITUTE_ID,
                'STUDENTS',
                SIGNUP_FORM_ID
            );
            const imageUrl = URL.createObjectURL(file);
            form.setValue('profilePictureUrl', imageUrl);
            form.setValue('instituteProfilePic', fileId);
        } catch (error) {
            console.error('Upload failed:', error);
        } finally {
            setIsUploading(false);
        }
    };

    return (
        <FormProvider {...form}>
            <form>
                <div className="flex w-full flex-col gap-5">
                    <h1 className="text-balance text-h1 text-neutral-900">{t('heading')}</h1>
                    <div className="flex items-center gap-4">
                        {form.getValues('profilePictureUrl') ? (
                            <img
                                src={form.getValues('profilePictureUrl')}
                                alt={t('logoAlt')}
                                className="size-20 shrink-0 rounded-lg border border-neutral-200 object-contain p-1"
                            />
                        ) : (
                            <span className="flex size-20 shrink-0 items-center justify-center rounded-lg border border-neutral-200 bg-neutral-50 text-neutral-500">
                                <Buildings size={28} />
                            </span>
                        )}
                        <div className="flex flex-col items-start gap-1">
                            <FileUploadComponent
                                fileInputRef={fileInputRef}
                                onFileSubmit={handleFileSubmit}
                                control={form.control}
                                name="instituteProfilePic"
                                acceptedFileTypes="image/*" // Optional - remove this line to accept all files
                            />
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                onClick={() => fileInputRef.current?.click()}
                                disabled={isUploading}
                            >
                                <UploadSimple className="size-4" />
                                {form.getValues('profilePictureUrl')
                                    ? t('changeLogo')
                                    : t('addLogo')}
                            </MyButton>
                            <p className="text-caption text-neutral-600">{t('logoHint')}</p>
                        </div>
                    </div>
                    <FormField
                        control={form.control}
                        name="instituteName"
                        render={({ field: { onChange, value, ...field } }) => (
                            <FormItem className="w-full">
                                <FormControl>
                                    <MyInput
                                        inputType="text"
                                        inputPlaceholder={t('instituteNamePlaceholder')}
                                        input={value}
                                        onChangeFunction={onChange}
                                        required={true}
                                        error={form.formState.errors.instituteName?.message}
                                        size="large"
                                        label={t('instituteNameLabel')}
                                        {...field}
                                        className="h-10 w-full"
                                    />
                                </FormControl>
                            </FormItem>
                        )}
                    />
                    <SelectField
                        label={t('instituteTypeLabel')}
                        name="instituteType"
                        options={InstituteType.map((option, index) => ({
                            value: option,
                            label: option,
                            _id: index,
                        }))}
                        control={form.control}
                        className="w-full sm:w-full"
                        required
                    />
                    <MyButton
                        type="button"
                        scale="large"
                        buttonType="primary"
                        layoutVariant="default"
                        onClick={form.handleSubmit(onSubmit)}
                        className="h-10 w-full"
                        disable={!isValid}
                    >
                        {t('continue')}
                    </MyButton>
                </div>
            </form>
        </FormProvider>
    );
};

export default Step1OrganizationSetup;
