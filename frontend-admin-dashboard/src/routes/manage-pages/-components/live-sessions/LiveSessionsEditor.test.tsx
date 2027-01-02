import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { LiveSessionsEditor } from './LiveSessionsEditor';

const show = (props: Record<string, unknown>) => {
    const updateComponent = vi.fn();
    render(
        <LiveSessionsEditor
            component={{ id: 'c1', props }}
            pageId="p1"
            updateComponent={updateComponent}
        />
    );
    return updateComponent;
};

describe('LiveSessionsEditor: when a card is clicked', () => {
    afterEach(cleanup);

    it('treats a section without the setting as popup', () => {
        show({ title: 'Live' });
        expect(screen.getByRole('combobox').textContent).toContain('Open details in a popup');
        expect(screen.getByText('Popup button label')).toBeTruthy();
        expect(screen.queryByText('Open in a new tab')).toBeNull();
    });

    it('offers the new-tab switch only for the full page and keeps the other props', () => {
        const updateComponent = show({ title: 'Live', openMode: 'page' });
        expect(screen.getByRole('combobox').textContent).toContain('Open the full class page');
        expect(screen.queryByText('Popup button label')).toBeNull();
        fireEvent.click(screen.getByRole('switch', { name: 'Open in a new tab' }));
        expect(updateComponent).toHaveBeenCalledWith('p1', 'c1', {
            props: { title: 'Live', openMode: 'page', openInNewTab: true },
        });
    });
});
