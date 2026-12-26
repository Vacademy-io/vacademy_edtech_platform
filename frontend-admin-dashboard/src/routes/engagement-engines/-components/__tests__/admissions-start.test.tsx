import { fireEvent, render, screen } from '@testing-library/react';
import { createInstance } from 'i18next';
import { useState } from 'react';
import { I18nextProvider } from 'react-i18next';
import { describe, expect, it, vi } from 'vitest';
import copy from '../../../../../public/locales/en/engagementEnginesCreateIndex.json';
import voiceCopy from '../../../../../public/locales/en/dashboardIndex.json';
import { hasAdmissionsDetails, type AdmissionsDetails } from '../../-services/brief';
import { AdmissionsBriefFields } from '../AdmissionsBriefFields';
import { SpokenField, appendSpoken } from '../SpokenField';
import { StartingPointPicker, type EngineUseCase } from '../StartingPointPicker';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get: vi.fn(), post: vi.fn() } }));
vi.mock('@/constants/urls', () => ({
    ASSISTANT_SPEECH_TO_TEXT: '/assistant/speech-to-text',
    ENGAGEMENT_TEMPLATES_BASE: '/engagement/template-proposals',
}));

const i18n = createInstance();
void i18n.init({
    lng: 'en',
    resources: { en: { engagementEnginesCreateIndex: copy, dashboardIndex: voiceCopy } },
    interpolation: { escapeValue: false },
});
const wrap = (ui: React.ReactNode) => render(<I18nextProvider i18n={i18n}>{ui}</I18nextProvider>);

describe('appendSpoken', () => {
    it('puts the spoken words after what is already there', () => {
        expect(appendSpoken('', '  B.Tech, four years ')).toBe('B.Tech, four years');
        expect(appendSpoken('B.Tech \n', 'and BBA')).toBe('B.Tech and BBA');
        expect(appendSpoken('B.Tech', '   ')).toBe('B.Tech');
    });
});

describe('hasAdmissionsDetails', () => {
    it('is true only when a box says something; the next step alone is not a detail', () => {
        expect(hasAdmissionsDetails({})).toBe(false);
        expect(hasAdmissionsDetails({ nextStep: 'APPLICATION', fees: '  ' })).toBe(false);
        expect(hasAdmissionsDetails({ fees: '90,000 a year' })).toBe(true);
    });
});

describe('StartingPointPicker', () => {
    function Harness() {
        const [value, setValue] = useState<EngineUseCase>('GENERAL');
        return <StartingPointPicker value={value} onChange={setValue} />;
    }

    it('offers admissions and blank, and says what admissions filled in once picked', () => {
        wrap(<Harness />);
        const admissions = screen.getByRole('radio', { name: /Admission enquiries/ });
        const blank = screen.getByRole('radio', { name: /Start blank/ });
        expect(blank).toHaveAttribute('aria-checked', 'true');
        expect(screen.queryByRole('status')).toBeNull();
        fireEvent.click(admissions);
        expect(admissions).toHaveAttribute('aria-checked', 'true');
        expect(screen.getByRole('status')).toHaveTextContent(copy.startingPoint.applied);
    });
});

describe('AdmissionsBriefFields', () => {
    it('has a box for every admissions fact and reports what is typed', () => {
        const onChange = vi.fn();
        const value: AdmissionsDetails = { fees: 'B.Tech 1,45,000' };
        wrap(<AdmissionsBriefFields value={value} onChange={onChange} />);
        const fields = copy.admissions.fields;
        Object.values(fields).forEach((f) => expect(screen.getByLabelText(f.label)).toBeVisible());
        expect(screen.getByLabelText(fields.fees.label)).toHaveValue('B.Tech 1,45,000');
        fireEvent.change(screen.getByLabelText(fields.programmes.label), {
            target: { value: 'B.Tech CSE, 4 years' },
        });
        expect(onChange).toHaveBeenCalledWith({
            fees: 'B.Tech 1,45,000',
            programmes: 'B.Tech CSE, 4 years',
        });
    });
});

describe('SpokenField', () => {
    it('still shows the field, with no microphone, where the browser cannot record', () => {
        wrap(
            <SpokenField label="The brief" htmlFor="b" required onSpoken={vi.fn()}>
                <textarea id="b" />
            </SpokenField>
        );
        expect(screen.getByLabelText(/The brief/)).toBeVisible();
        expect(screen.queryByRole('button')).toBeNull();
    });
});
