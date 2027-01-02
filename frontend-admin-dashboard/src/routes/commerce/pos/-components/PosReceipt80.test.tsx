/** POS review follow-ups: leaving a screen with a print in progress ends it (packing slips print later). */
import { render } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }) }));

import { screen } from '@testing-library/react';
import { PRINTING_CLASS, printReceipt } from '../-shared/pos-receipt';
import { saleAnswer } from '../-shared/pos-test-fixtures';
import useInstituteLogoStore from '@/components/common/layout-container/sidebar/institutelogo-global-zustand';
import { PosReceipt80, PrintPortal } from './PosReceipt80';

describe('PrintPortal', () => {
    it('removes the printing class when it unmounts', () => {
        vi.spyOn(window, 'print').mockImplementation(() => undefined);
        const view = render(
            <PrintPortal>
                <div className="pos-receipt-print" />
            </PrintPortal>
        );
        printReceipt(window);
        expect(document.body.classList.contains(PRINTING_CLASS)).toBe(true);
        view.unmount();
        expect(document.body.classList.contains(PRINTING_CLASS)).toBe(false);
    });

    it('the print CSS takes everything but the receipt out of the layout (no blank feed)', () => {
        const css = readFileSync(resolve(__dirname, 'pos-receipt.css'), 'utf8');
        expect(css).toContain('body.pos-printing > :not(.pos-receipt-print)');
        expect(css).toMatch(/display:\s*none/);
        expect(css).not.toMatch(/visibility:\s*hidden/);
    });
});

describe('PosReceipt80 print settings', () => {
    const receipt = saleAnswer().receipt;

    it('a shop with no saved settings prints as before: no footer line, no logo', () => {
        useInstituteLogoStore.getState().setInstituteLogo('https://cdn.example/logo.png');
        render(<PosReceipt80 receipt={receipt} />);
        expect(screen.queryByTestId('receipt-footer')).toBeNull();
        expect(screen.queryByTestId('receipt-logo')).toBeNull();
        expect(screen.getByText('pos.receipt.thanks')).toBeTruthy();
    });

    it('the footer prints in the bill language, else the other one; the logo when switched on', () => {
        useInstituteLogoStore.getState().setInstituteLogo('https://cdn.example/logo.png');
        const view = render(
            <PosReceipt80 receipt={receipt} settings={{ width_mm: 80, footer: { hi: 'धन्यवाद', en: 'Visit again' }, show_logo: true }} />
        );
        expect(screen.getByTestId('receipt-footer').textContent).toBe('Visit again');
        expect(screen.getByTestId('receipt-logo').getAttribute('src')).toBe('https://cdn.example/logo.png');
        view.unmount();
        render(<PosReceipt80 receipt={receipt} settings={{ width_mm: 80, footer: { hi: 'धन्यवाद', en: '' }, show_logo: true }} />);
        expect(screen.getByTestId('receipt-footer').textContent).toBe('धन्यवाद');
    });

    it('no logo prints when the institute has none', () => {
        useInstituteLogoStore.getState().setInstituteLogo('');
        render(<PosReceipt80 receipt={receipt} settings={{ width_mm: 80, footer: { hi: '', en: '' }, show_logo: true }} />);
        expect(screen.queryByTestId('receipt-logo')).toBeNull();
    });
});
