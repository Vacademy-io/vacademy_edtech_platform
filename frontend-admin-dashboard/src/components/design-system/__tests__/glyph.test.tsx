import { describe, expect, it } from 'vitest';
import { hasGlyph } from '../glyph';
import { AUTOMATION_FEATURES } from '@/routes/settings/-components/Automations/automation-recipes';
import { WORKFLOW_NODE_TYPES } from '@/types/workflow/workflow-types';
import { NODE_TYPE_REGISTRY } from '@/types/chatbot-flow/chatbot-flow-types';

describe('Glyph', () => {
    it('has a line icon for every automation, workflow step and chatbot step', () => {
        const used = [
            ...AUTOMATION_FEATURES.flatMap((f) => [f.icon, ...f.recipes.map((r) => r.icon)]),
            ...WORKFLOW_NODE_TYPES.map((n) => n.icon),
            ...NODE_TYPE_REGISTRY.map((n) => n.icon),
        ];
        expect(used.length).toBeGreaterThan(40);
        expect(used.filter((icon) => !hasGlyph(icon))).toEqual([]);
    });

    it('ignores the emoji variation selector', () => {
        expect(hasGlyph('⚙️')).toBe(true);
        expect(hasGlyph('⚙')).toBe(true);
        expect(hasGlyph('🦄')).toBe(false);
    });
});
