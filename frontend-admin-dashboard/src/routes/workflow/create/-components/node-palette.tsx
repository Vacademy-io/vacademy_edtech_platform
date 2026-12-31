import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useStoreApi } from 'reactflow';
import { WORKFLOW_NODE_TYPES } from '@/types/workflow/workflow-types';
import { useWorkflowBuilderStore } from '../-stores/workflow-builder-store';
import { Button } from '@/components/ui/button';
import { NodeHelpTooltip } from './node-help-tooltip';
import { Glyph } from '@/components/design-system/glyph';
import { SearchField } from '@/components/design-system/search-field';

const categories = [
    'Triggers',
    'Data',
    'Actions',
    'Notifications',
    'Integrations',
    'Logic',
] as const;

export function NodePalette() {
    const { t } = useTranslation('workflowNodePalette');
    const addNode = useWorkflowBuilderStore((s) => s.addNode);
    const flowStore = useStoreApi();
    // Drop a new node in the middle of what the canvas shows right now. The old fixed grid put the
    // 3rd, 6th… node far to the right, outside the visible canvas, until the admin pressed Fit view.
    const visibleCenter = () => {
        const { width, height, transform } = flowStore.getState();
        const [tx, ty, zoom] = transform;
        if (!width || !height || !zoom) return undefined;
        const stagger = (useWorkflowBuilderStore.getState().nodes.length % 5) * 30;
        return { x: (width / 2 - tx) / zoom - 110 + stagger, y: (height / 2 - ty) / zoom - 40 + stagger };
    };
    const workflowType = useWorkflowBuilderStore((s) => s.workflowType);
    const [search, setSearch] = useState('');

    const filteredNodeTypes = WORKFLOW_NODE_TYPES.filter((n) => {
        // Hide TRIGGER from palette — it's auto-managed by Workflow Settings
        if (n.type === 'TRIGGER') return false;
        // Hide ROUTER — internal use only
        if (n.type === 'ROUTER') return false;
        if (!search) return true;
        return (
            n.label.toLowerCase().includes(search.toLowerCase()) ||
            n.type.toLowerCase().includes(search.toLowerCase())
        );
    });

    return (
        <div className="flex h-full flex-col gap-4 overflow-y-auto p-4">
            <h3 className="text-body font-semibold text-neutral-900">{t('addNodes')}</h3>
            <SearchField
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                onClear={() => setSearch('')}
                placeholder={t('searchPlaceholder')}
                fill
            />
            {categories.map((category) => {
                const nodesInCategory = filteredNodeTypes.filter(
                    (n) => n.category === category
                );
                if (nodesInCategory.length === 0) return null;

                return (
                    <div key={category}>
                        <p className="mb-1.5 text-caption font-medium text-gray-500">
                            {t(`categories.${category}`)}
                        </p>
                        <div className="flex flex-col gap-1">
                            {nodesInCategory.map((nodeType) => (
                                <div key={nodeType.type} className="flex items-center gap-1">
                                    <Button
                                        variant="ghost"
                                        size="sm"
                                        className="flex-1 justify-start gap-2 text-left"
                                        onClick={() =>
                                            addNode(nodeType.type, nodeType.label, visibleCenter())
                                        }
                                    >
                                        <Glyph of={nodeType.icon} className="size-4" />
                                        <span className="text-body">
                                            {nodeType.label}
                                        </span>
                                    </Button>
                                    <NodeHelpTooltip nodeType={nodeType.type} />
                                </div>
                            ))}
                        </div>
                    </div>
                );
            })}
        </div>
    );
}
