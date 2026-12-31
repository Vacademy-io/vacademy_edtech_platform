import { createLazyFileRoute, useNavigate, useParams } from '@tanstack/react-router';
import { TokenKey } from '@/constants/auth/tokens';
import { loginUser } from '@/hooks/login/login-button';
import { setAuthorizationCookie } from '@/lib/auth/sessionUtility';
import { handleLoginFlow, navigateFromLoginFlow } from '@/lib/auth/loginFlowHandler';
import { loginSchema } from '@/schemas/login/login';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import {
  isSecondStepChallenge,
  type SecondStepChallenge,
  type SignInTokens,
} from '@/lib/auth/sign-in-step';
import { SignInFrame } from '../-components/LoginPages/layout/sign-in-frame';
import { SecondStepPage } from '../-components/LoginPages/sections/SecondStepPage';
import { Working } from '../-components/LoginPages/ui/sign-in-parts';
import { toast } from 'sonner';
import { z } from 'zod';
import CryptoJS from 'crypto-js';
import { useTranslation } from 'react-i18next';

export const Route = createLazyFileRoute('/login/$key/')({
  component: RouteComponent,
});

type FormValues = z.infer<typeof loginSchema>;

function RouteComponent() {
  const { t } = useTranslation('loginKeyIndex');
  const queryClient = useQueryClient();
  const { key } = useParams({ from: '/login/$key/' });
  const secretKey = 'asjhdjyehbadkjakykajnasdajgasdas';
  const bytes = CryptoJS.AES.decrypt(key, secretKey);
  const text = bytes.toString(CryptoJS.enc.Utf8);
  const credentials = JSON.parse(text);

  const navigate = useNavigate();

  const [secondStep, setSecondStep] = useState<SecondStepChallenge | null>(null);

  const finishSignIn = async (response: SignInTokens) => {
    const result = await handleLoginFlow({
      loginMethod: 'demo_account',
      accessToken: response.accessToken,
      refreshToken: response.refreshToken,
      queryClient
    });

    if (result.shouldShowInstituteSelection) {
      window.location.href = '/login?showInstituteSelection=true';
    } else {
      navigateFromLoginFlow(result);
    }
  };

  const mutation = useMutation({
    mutationFn: (values: FormValues) => loginUser(values.username, values.password),
    onSuccess: async (response) => {
      if (isSecondStepChallenge(response)) {
        setSecondStep(response);
        return;
      }
      if (response) {
        await finishSignIn(response);
      } else {
        toast.error(t('loginError'), {
          description: t('invalidCredentials'),
          className: 'error-toast',
          duration: 3000,
        });
      }
    },
    onError: (error: unknown) => {
      console.error(error);
    },
  });

  useEffect(() => {
    setTimeout(() => {
      mutation.mutate({
        username: credentials.username,
        password: credentials.password,
      });
    }, 10);
  }, []);

  if (secondStep) {
    return (
      <SecondStepPage
        challenge={secondStep}
        onSignedIn={finishSignIn}
        onBack={() => navigate({ to: '/login' })}
      />
    );
  }

  return (
    <SignInFrame>
      <p role="status" className="flex items-center justify-center gap-2 text-body text-neutral-600">
        <Working>{t('loadingDemoAccount')}</Working>
      </p>
    </SignInFrame>
  );
}
