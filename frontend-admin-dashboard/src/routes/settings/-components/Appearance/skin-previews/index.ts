import type { ComponentType } from 'react';
import type { StudentUiType } from '@/types/theme-role-settings';
import { CleanerPlayModel } from './CleanerPlayModel';
import { CoachingModel } from './CoachingModel';
import { CorporateModel } from './CorporateModel';
import { DefaultModel } from './DefaultModel';
import { FunModel } from './FunModel';
import { NeonCityModel } from './NeonCityModel';
import { CalmModel, ClinicModel, PulseModel, StageModel } from './UseCaseModel';
import { PlayModel } from './PlayModel';
import { VibrantModel } from './VibrantModel';
import type { SkinModelProps } from './types';

/** A scale model of the learner app for every skin an admin can pick. */
export const SKIN_MODELS: Record<StudentUiType, ComponentType<SkinModelProps>> = {
    default: DefaultModel,
    vibrant: VibrantModel,
    play: PlayModel,
    cleanerPlay: CleanerPlayModel,
    corporate: CorporateModel,
    fun: FunModel,
    neonCity: NeonCityModel,
    stage: StageModel,
    calm: CalmModel,
    pulse: PulseModel,
    clinic: ClinicModel,
    coaching: CoachingModel,
};

/** The order the picker lists them in. */
export const SKIN_ORDER: ReadonlyArray<StudentUiType> = [
    'default',
    'vibrant',
    'play',
    'cleanerPlay',
    'corporate',
    'coaching',
    'fun',
    'neonCity',
    'stage',
    'calm',
    'pulse',
    'clinic',
];

export { PhoneFrame } from './PhoneFrame';
export { brandPalette } from './palette';
export { MODEL_SCREENS, type ModelCopy, type ModelScreen } from './types';
