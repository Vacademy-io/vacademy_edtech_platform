import { describe, expect, it, vi } from 'vitest';
import { TemplateVariableResolverManager } from '../resolver-manager';

describe('TemplateVariableResolverManager.extractVariables', () => {
    vi.spyOn(console, 'log').mockImplementation(() => {});
    const manager = new TemplateVariableResolverManager();

    it('ignores CSS rules in an HTML email <style> block', () => {
        const html = `<html><head><style>
            body { padding:0; }
            table { border-collapse:collapse;mso-table-lspace:0pt;mso-table-rspace:0pt; }
            @media (max-width:600px){ .wrap{ width:100% !important; } }
        </style></head><body>Hi {{name}}, welcome to {{institute_name}}. {{name}}</body></html>`;

        expect(manager.extractVariables(html)).toEqual(['{{name}}', '{{institute_name}}']);
    });

    it('does not treat single-brace text as a variable', () => {
        expect(manager.extractVariables('Use code {SAVE10} today, {{first_name}}')).toEqual([
            '{{first_name}}',
        ]);
    });
});
