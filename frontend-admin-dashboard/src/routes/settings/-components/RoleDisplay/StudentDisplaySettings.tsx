import React, { Suspense, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { UnsavedChangesBar } from '@/components/common/unsaved-changes-bar';
import { Card, CardHeader, CardTitle, CardDescription } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { Button } from '@/components/ui/button';
import {
    ArrowUp,
    ArrowDown,
    Check,
    CaretDown,
    CaretLeft,
    CaretRight,
    CircleNotch,
    FilePdf,
    Eye,
} from '@phosphor-icons/react';
import { toast } from 'sonner';
import { downloadTutorialGuidePdf } from '@/routes/settings/-utils/tutorial-guide';
import {
    SettingsPageShell,
    SettingsSectionsLayout,
    type SettingsSectionGroup,
} from '@/components/settings/shell';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import {
    getLearnerTourOptions,
    LEARNER_TOUR_KEYS,
    type StudentDisplaySettingsData,
    type StudentCourseDetailsTabId,
    type StudentAllCoursesTabId,
    type StudentAllCoursesSettings,
    type StudentAllCoursesCustomTab,
    type StudentAllCoursesCustomTabType,
    type OutlineMode,
    type StudentDefaultProvider,
    type PasswordStrategy,
    type PasswordDelivery,
    type StudentAuthPresentation,
    type SlidesSidebarNavigation,
    type ContentCardImageFit,
    type EnrolledCourseLayout,
    type FeedbackTrigger,
    type StudentDashboardWidgetConfig,
    type StudentProfileSettings,
    type StudentUiType,
    RETIRED_WIDGET_IDS,
    WIDGET_LABELS,
} from '@/types/student-display-settings';
import { Checkbox } from '@/components/ui/checkbox';
import { MultiSelect } from '@/components/design-system/multi-select';
import {
    LearnerHomeManagedNotice,
    useLearnerHomeIsLive,
} from '@/routes/learner-home/-components/LearnerHomeManagedNotice';
import { cn } from '@/lib/utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useQuery } from '@tanstack/react-query';
import { getInstituteId } from '@/constants/helper';
import { getAllProductPages } from '@/routes/manage-pages/product-pages/-services/product-pages-service';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    fetchStudentDisplaySettingsForEdit,
    isCustomWidget,
    newCustomWidgetId,
    saveStudentDisplaySettings,
} from '@/services/student-display-settings';
import MaxActiveSessionsSetting from './MaxActiveSessionsSetting';
import { UsernameStrategyFields } from './UsernameStrategyFields';
import { ReadAloudFields } from './ReadAloudFields';
import { StudentLayoutCard } from './StudentLayoutCard';
import { StudentLivePreview } from './StudentLivePreview';
import { ThemeEditor, type ThemeEditorDraft } from '../Appearance/ThemeEditor';
import { SectionCard } from '@/components/design-system/section-card';
import { SearchField } from '@/components/design-system/search-field';
import { actionName } from '@/lib/action-names';
import { codeWords } from '@/lib/code-words';

/**
 * The widget rows this screen renders: retired ids filtered out (the learner
 * dashboard reads none of them, so their toggles did nothing), rest sorted by
 * order. Both the list and moveWidget go through here so the "move up/down"
 * indices always refer to the rows the admin can actually see.
 */
function widgetRows(widgets: StudentDashboardWidgetConfig[]): StudentDashboardWidgetConfig[] {
    return widgets
        .filter((w) => !RETIRED_WIDGET_IDS.has(w.id))
        .sort((a, b) => (a.order || 0) - (b.order || 0));
}

function getStudentDisplaySections(t: TFunction): SettingsSectionGroup[] {
    return [
        {
            sections: [
                { id: 'grp-theme', label: t('sections.themeLayout') },
                { id: 'grp-layout', label: t('sections.layoutNav') },
                { id: 'grp-learning', label: t('sections.learningExperience') },
                { id: 'grp-profile', label: t('sections.profilePermissions') },
                { id: 'grp-account', label: t('sections.loginAccount') },
                {
                    id: 'grp-notifications',
                    label: t('sections.notificationsRedirect'),
                },
            ],
        },
    ];
}

// Profile-tab cards an admin can hide one by one; labels are profilePage.<key>.
const PROFILE_CARD_TOGGLES = [
    'hideProgressStats',
    'hideBadgesRank',
    'hideLanguage',
    'hideAcademicJourney',
    'hideContactLocation',
    'hideGuardianInfo',
    'hideTermsCard',
] as const satisfies ReadonlyArray<keyof StudentProfileSettings>;

export default function StudentDisplaySettings(): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    const STUDENT_DISPLAY_SECTIONS = getStudentDisplaySections(t);
    // Precomputed labels for the tab/sub-tab list renderers below: those loops
    // use `t` as the loop variable name for the tab item (matching the
    // surrounding helper functions), which shadows the translate function, so
    // the strings they need are resolved here instead of via inline t() calls.
    const tCommonLabel = t('common.label');
    const tCommonRoute = t('common.route');
    const tCommonVisible = t('common.visible');
    const tCommonRemove = t('common.remove');
    const tSidebarRemoveTab = t('sidebar.removeTab');
    const tSidebarSubTabs = t('sidebar.subTabs');
    const tSidebarAddSubTab = t('sidebar.addSubTab');
    const [settings, setSettings] = useState<StudentDisplaySettingsData | null>(null);
    const [saving, setSaving] = useState(false);
    const [hasChanges, setHasChanges] = useState(false);
    const [downloadingGuide, setDownloadingGuide] = useState(false);
    const [loadFailed, setLoadFailed] = useState(false);
    // Live preview: the learner app in a device frame, fed the unsaved
    // settings below plus the Theme section's unsaved theme.
    const [previewOpen, setPreviewOpen] = useState(false);
    const [themeDraft, setThemeDraft] = useState<ThemeEditorDraft | null>(null);
    // The open tab is owned here so the settings finder and the "On this tab"
    // chips can jump to any card, on any tab.
    const [activeSection, setActiveSection] = useState(
        STUDENT_DISPLAY_SECTIONS[0]!.sections[0]!.id
    );
    const jumpToCard = (cardId: string) => {
        const entry = SETTINGS_CARD_INDEX.find((c) => c.id === cardId);
        if (entry) setActiveSection(entry.section);
        // After the tab switch has rendered: bring the card into view and
        // flash a ring so the eye lands on it.
        window.setTimeout(() => {
            const el = document.getElementById(cardId);
            if (!el) return;
            el.scrollIntoView({ behavior: 'smooth', block: 'start' });
            el.classList.add('ring-2', 'ring-primary-400', 'rounded-lg');
            window.setTimeout(
                () => el.classList.remove('ring-2', 'ring-primary-400', 'rounded-lg'),
                1800
            );
        }, 60);
    };

    // Snapshot of the last loaded/saved state for the Discard button in the
    // sticky unsaved-changes bar.
    const pristineSettingsRef = useRef<StudentDisplaySettingsData | null>(null);

    useEffect(() => {
        // Always read the server copy here: this screen saves the whole blob
        // back, so editing a stale cached copy would silently revert anything
        // changed since (another admin, or a direct fix). On failure settings
        // stay null, so nothing can be saved over the real values.
        fetchStudentDisplaySettingsForEdit()
            .then((s) => {
                setSettings(s);
                pristineSettingsRef.current = s;
            })
            .catch(() => {
                setSettings(null);
                setLoadFailed(true);
            });
    }, []);

    // The theme editor on this page has its own Save, which can rewrite ui.type
    // (the fallback for learner apps that predate a skin). Keep this page's copy
    // and its pristine copy in step, so this page's Save does not put the old
    // value back and the change is not shown as unsaved.
    const keepUiTypeInStep = (type: StudentUiType) => {
        const withType = (s: StudentDisplaySettingsData) => ({ ...s, ui: { ...s.ui, type } });
        setSettings((prev) => (prev ? withType(prev) : prev));
        if (pristineSettingsRef.current) {
            pristineSettingsRef.current = withType(pristineSettingsRef.current);
        }
    };

    const update = <K extends keyof StudentDisplaySettingsData>(
        key: K,
        value: StudentDisplaySettingsData[K]
    ) => {
        setSettings((prev) => (prev ? { ...prev, [key]: value } : prev));
        setHasChanges(true);
    };

    const learnerHomeLive = useLearnerHomeIsLive();
    const { instituteDetails } = useInstituteDetailsStore();
    const courseTagOptions = Array.from(new Set(instituteDetails?.tags ?? [])).map((tag) => ({
        label: tag,
        value: tag,
    }));

    // Course picker: every course the institute has a batch of, once each.
    const courseOptions = Array.from(
        new Map(
            (instituteDetails?.batches_for_sessions ?? [])
                .filter((b) => b?.package_dto?.id)
                .map((b) => [
                    b.package_dto.id,
                    { label: b.package_dto.package_name || b.package_dto.id, value: b.package_dto.id },
                ])
        ).values()
    ).sort((a, b) => a.label.localeCompare(b.label));

    const needsProductPages = (settings?.allCourses.customTabs ?? []).some(
        (tab) => tab.type === 'PRODUCT_PAGES'
    );
    const productPagesQuery = useQuery({
        queryKey: ['student-display-custom-tab-product-pages', getInstituteId()],
        queryFn: () => getAllProductPages(getInstituteId() ?? ''),
        enabled: needsProductPages && !!getInstituteId(),
        staleTime: 5 * 60 * 1000,
    });
    const productPageOptions = (productPagesQuery.data ?? [])
        .filter((page) => page.status === 'ACTIVE')
        .map((page) => ({ label: page.name || page.code, value: page.code }));

    const CUSTOM_TAB_TYPES: StudentAllCoursesCustomTabType[] = [
        'LIVE_SESSIONS',
        'FREE_COURSES',
        'COURSES',
        'PRODUCT_PAGES',
        'TAG',
    ];

    /** Mirrors the learner app: a tab it would hide is flagged here. */
    const isCustomTabIncomplete = (tab: StudentAllCoursesCustomTab) => {
        if (!tab.label.trim()) return true;
        switch (tab.type ?? 'TAG') {
            case 'TAG':
                return tab.tags.length === 0;
            case 'COURSES':
                return (tab.courseIds ?? []).length === 0;
            case 'PRODUCT_PAGES':
                return (tab.productPages ?? []).length === 0;
            default:
                return false;
        }
    };

    // Built-in and custom Courses-page tabs share one `order` sequence, so
    // they are listed and reordered together even though they are stored apart.
    const sortedCourseTabs = (allCourses: StudentAllCoursesSettings) =>
        [
            ...allCourses.tabs.map((tab) => ({ ...tab, isCustom: false as const })),
            ...(allCourses.customTabs ?? []).map((tab) => ({ ...tab, isCustom: true as const })),
        ].sort((a, b) => (a.order || 0) - (b.order || 0));

    const moveCourseTab = (targetId: string, direction: 'up' | 'down') => {
        if (!settings) return;
        const all = settings.allCourses;
        const sorted = sortedCourseTabs(all);
        const idx = sorted.findIndex((tab) => tab.id === targetId);
        const swapIdx = direction === 'up' ? idx - 1 : idx + 1;
        if (idx < 0 || swapIdx < 0 || swapIdx >= sorted.length) return;
        // Renumber densely first: legacy blobs can carry duplicate orders.
        const orderById = new Map(sorted.map((tab, i) => [tab.id, i + 1]));
        orderById.set(sorted[idx]!.id, swapIdx + 1);
        orderById.set(sorted[swapIdx]!.id, idx + 1);
        update('allCourses', {
            ...all,
            tabs: all.tabs.map((tab) => ({ ...tab, order: orderById.get(tab.id) ?? tab.order })),
            customTabs: (all.customTabs ?? []).map((tab) => ({
                ...tab,
                order: orderById.get(tab.id) ?? tab.order,
            })),
        });
    };

    const updateCustomCourseTab = (
        id: string,
        patch: Partial<NonNullable<StudentAllCoursesSettings['customTabs']>[number]>
    ) => {
        if (!settings) return;
        update('allCourses', {
            ...settings.allCourses,
            customTabs: (settings.allCourses.customTabs ?? []).map((tab) =>
                tab.id === id ? { ...tab, ...patch } : tab
            ),
        });
    };

    const addCustomCourseTab = () => {
        if (!settings) return;
        const all = settings.allCourses;
        const maxOrder = sortedCourseTabs(all).reduce((m, tab) => Math.max(m, tab.order || 0), 0);
        update('allCourses', {
            ...all,
            customTabs: [
                ...(all.customTabs ?? []),
                {
                    id: `custom-${Date.now()}`,
                    label: '',
                    type: 'LIVE_SESSIONS',
                    tags: [],
                    courseIds: [],
                    productPages: [],
                    order: maxOrder + 1,
                    visible: true,
                },
            ],
        });
    };

    const removeCustomCourseTab = (id: string) => {
        if (!settings) return;
        update('allCourses', {
            ...settings.allCourses,
            customTabs: (settings.allCourses.customTabs ?? []).filter((tab) => tab.id !== id),
        });
    };

    const onSave = async () => {
        if (!settings) return;
        setSaving(true);
        try {
            await saveStudentDisplaySettings(settings);
            pristineSettingsRef.current = settings;
            setHasChanges(false);
        } finally {
            setSaving(false);
        }
    };

    const discardChanges = () => {
        if (!pristineSettingsRef.current) return;
        setSettings(pristineSettingsRef.current);
        setHasChanges(false);
    };

    // Helpers for custom tabs/sub-tabs and widgets
    const addCustomTab = () => {
        if (!settings) return;
        const nextOrder = (settings.sidebar.tabs?.length || 0) + 1;
        const newTab = {
            id: `custom-tab-${Date.now()}`,
            label: t('sidebar.defaultTabLabel'),
            route: '/',
            order: nextOrder,
            visible: true,
            isCustom: true,
            subTabs: [] as Array<{
                id: string;
                label?: string;
                route: string;
                order: number;
                visible: boolean;
            }>,
        };
        update('sidebar', { ...settings.sidebar, tabs: [...settings.sidebar.tabs, newTab] });
    };

    const removeTab = (tabId: string) => {
        if (!settings) return;
        const tab = settings.sidebar.tabs.find((t) => t.id === tabId);
        if (!tab?.isCustom) return; // Only allow removing custom tabs
        update('sidebar', {
            ...settings.sidebar,
            tabs: settings.sidebar.tabs.filter((t) => t.id !== tabId),
        });
    };

    const updateTabField = (
        tabId: string,
        field: 'label' | 'route' | 'order' | 'visible',
        value: string | number | boolean
    ) => {
        if (!settings) return;
        const tabs = settings.sidebar.tabs.map((t) =>
            t.id === tabId ? { ...t, [field]: value } : t
        );
        update('sidebar', { ...settings.sidebar, tabs });
    };

    const addSubTab = (tabId: string) => {
        if (!settings) return;
        const tabs = settings.sidebar.tabs.map((tb) => {
            if (tb.id !== tabId) return tb;
            const nextOrder = ((tb.subTabs?.length || 0) + 1) as number;
            const sub = {
                id: `custom-sub-${Date.now()}`,
                label: t('sidebar.defaultSubTabLabel'),
                route: '/',
                order: nextOrder,
                visible: true,
            };
            return { ...tb, subTabs: [...(tb.subTabs || []), sub] };
        });
        update('sidebar', { ...settings.sidebar, tabs });
    };

    const removeSubTab = (tabId: string, subId: string) => {
        if (!settings) return;
        const tabs = settings.sidebar.tabs.map((t) => {
            if (t.id !== tabId) return t;
            // Allow removal for custom subs we created (id starts with custom-sub-)
            const filtered = (t.subTabs || []).filter(
                (s) => s.id !== subId || !s.id.startsWith('custom-sub-')
            );
            return { ...t, subTabs: filtered };
        });
        update('sidebar', { ...settings.sidebar, tabs });
    };

    const addCustomWidget = () => {
        if (!settings) return;
        const widgets = settings.dashboard.widgets ?? [];
        // After the last row, even when earlier removals left gaps in the order.
        const nextOrder = widgets.reduce((max, w) => Math.max(max, w.order || 0), 0) + 1;
        const custom = {
            id: newCustomWidgetId(widgets.map((w) => w.id)),
            title: t('widgets.defaultTitle'),
            subTitle: '',
            link: '/',
            order: nextOrder,
            visible: true,
            isCustom: true,
        };
        update('dashboard', { widgets: [...widgets, custom] });
    };

    const removeWidgetAt = (index: number) => {
        if (!settings) return;
        const list = [...settings.dashboard.widgets];
        const item = list[index];
        if (!isCustomWidget(item)) return; // only custom widgets
        list.splice(index, 1);
        update('dashboard', { widgets: list });
    };

    // Move sidebar tab up/down
    const moveTab = (tabId: string, direction: 'up' | 'down') => {
        if (!settings) return;
        const sorted = [...settings.sidebar.tabs].sort((a, b) => (a.order || 0) - (b.order || 0));
        const idx = sorted.findIndex((t) => t.id === tabId);
        if (idx < 0) return;
        const swapIdx = direction === 'up' ? idx - 1 : idx + 1;
        if (swapIdx < 0 || swapIdx >= sorted.length) return;
        const current = sorted[idx]!;
        const swap = sorted[swapIdx]!;
        const tabs = settings.sidebar.tabs.map((t) => {
            if (t.id === current.id) return { ...t, order: swap.order };
            if (t.id === swap.id) return { ...t, order: current.order };
            return t;
        });
        update('sidebar', { ...settings.sidebar, tabs });
    };

    // Move sub-tab up/down
    const moveSubTab = (tabId: string, subId: string, direction: 'up' | 'down') => {
        if (!settings) return;
        const tabs = settings.sidebar.tabs.map((t) => {
            if (t.id !== tabId) return t;
            const sorted = [...(t.subTabs || [])].sort((a, b) => (a.order || 0) - (b.order || 0));
            const idx = sorted.findIndex((s) => s.id === subId);
            if (idx < 0) return t;
            const swapIdx = direction === 'up' ? idx - 1 : idx + 1;
            if (swapIdx < 0 || swapIdx >= sorted.length) return t;
            const current = sorted[idx]!;
            const swap = sorted[swapIdx]!;
            return {
                ...t,
                subTabs: (t.subTabs || []).map((s) => {
                    if (s.id === current.id) return { ...s, order: swap.order };
                    if (s.id === swap.id) return { ...s, order: current.order };
                    return s;
                }),
            };
        });
        update('sidebar', { ...settings.sidebar, tabs });
    };

    // Move widget up/down
    const moveWidget = (widgetIdx: number, direction: 'up' | 'down') => {
        if (!settings) return;
        // Same filtered+sorted list the UI renders, so the swap target is the
        // row directly above/below on screen — a hidden retired entry must not
        // silently absorb the move.
        const sorted = widgetRows(settings.dashboard.widgets);
        const swapIdx = direction === 'up' ? widgetIdx - 1 : widgetIdx + 1;
        if (swapIdx < 0 || swapIdx >= sorted.length) return;
        const current = sorted[widgetIdx]!;
        const swap = sorted[swapIdx]!;
        // Identity match: rows are swapped by object, not by id+order, so two
        // rows that happen to share an order cannot swap the wrong pair.
        const widgets = settings.dashboard.widgets.map((w) => {
            if (w === current) return { ...w, order: swap.order };
            if (w === swap) return { ...w, order: current.order };
            return w;
        });
        update('dashboard', { widgets });
    };

    // Generic swap for simple tab arrays
    const swapTabOrder = <T extends { id: string; order: number }>(
        items: T[],
        targetId: string,
        direction: 'up' | 'down'
    ): T[] => {
        const sorted = [...items].sort((a, b) => (a.order || 0) - (b.order || 0));
        const idx = sorted.findIndex((t) => t.id === targetId);
        if (idx < 0) return items;
        const swapIdx = direction === 'up' ? idx - 1 : idx + 1;
        if (swapIdx < 0 || swapIdx >= sorted.length) return items;
        const current = sorted[idx]!;
        const swap = sorted[swapIdx]!;
        return items.map((t) => {
            if (t.id === current.id) return { ...t, order: swap.order };
            if (t.id === swap.id) return { ...t, order: current.order };
            return t;
        });
    };

    if (!settings) {
        return (
            <div className={cn('text-sm', loadFailed && 'text-danger-600')}>
                {loadFailed ? t('loadError') : t('loading')}
            </div>
        );
    }

    return (
        <SettingsPageShell
            title={t('page.title')}
            description={t('page.description')}
            maxWidth={previewOpen ? false : 'max-w-7xl'}
        >
            <div className={cn(previewOpen && 'xl:flex xl:items-start xl:gap-6')}>
            <div className="min-w-0 flex-1">
            {/* Save is handled by the sticky UnsavedChangesBar at the bottom of
                the viewport, so the redundant top + bottom buttons that used
                to live here have been removed. */}
            <SettingsFinder sections={STUDENT_DISPLAY_SECTIONS} onJump={jumpToCard} />
            <SettingsSectionsLayout
                groups={STUDENT_DISPLAY_SECTIONS}
                activeId={activeSection}
                onActiveIdChange={setActiveSection}
                toolbar={
                    <Button
                        variant={previewOpen ? 'secondary' : 'outline'}
                        size="sm"
                        onClick={() => setPreviewOpen((open) => !open)}
                    >
                        <Eye className="size-4" />
                        {previewOpen ? t('toolbar.hidePreview') : t('toolbar.livePreview')}
                    </Button>
                }
            >
            <section id="grp-layout" className="space-y-6">
            <SectionJumpChips sectionId="grp-layout" onJump={jumpToCard} />
            <SectionCard
                id="sd-sidebar"
                title={t('sidebar.cardTitle')}
                description={t('sidebar.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-3"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label>{t('sidebar.visibleLabel')}</Label>
                        <Switch aria-label={t('sidebar.visibleLabel')}
                            checked={settings.sidebar.visible}
                            onCheckedChange={(v) =>
                                update('sidebar', { ...settings.sidebar, visible: v })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <div>
                            <Label>{t('sidebar.appLinksLabel')}</Label>
                            <p className="text-caption text-neutral-500">
                                {t('sidebar.appLinksHelp')}
                            </p>
                        </div>
                        <Switch aria-label={t('sidebar.appLinksLabel')}
                            // Undefined means "not saved yet", which the learner app
                            // reads as on — so the switch must show on for it too.
                            checked={settings.sidebar.appLinks !== false}
                            onCheckedChange={(v) =>
                                update('sidebar', { ...settings.sidebar, appLinks: v })
                            }
                        />
                    </div>
                    <div className="mb-3 flex items-center gap-2">
                        <Button type="button" onClick={addCustomTab} size="sm" variant="secondary">
                            {t('sidebar.addCustomTab')}
                        </Button>
                    </div>
                    <div className="space-y-2">
                        {(() => {
                            const sortedTabs = settings.sidebar.tabs
                                .slice()
                                .sort((a, b) => (a.order || 0) - (b.order || 0));
                            return sortedTabs.map((t, tabIdx) => (
                                <div key={t.id} className="space-y-2 rounded border p-2">
                                    <div className="flex items-center gap-2">
                                        <div className="flex flex-col items-center gap-0.5">
                                            <Button title={actionName('moveUp')} variant="ghost" size="icon" className="h-6 w-6" disabled={tabIdx === 0} onClick={() => moveTab(t.id, 'up')}>
                                                <ArrowUp className="h-3 w-3" />
                                            </Button>
                                            <span className="text-xs text-muted-foreground">{tabIdx + 1}</span>
                                            <Button title={actionName('moveDown')} variant="ghost" size="icon" className="h-6 w-6" disabled={tabIdx === sortedTabs.length - 1} onClick={() => moveTab(t.id, 'down')}>
                                                <ArrowDown className="h-3 w-3" />
                                            </Button>
                                        </div>
                                        <div className="flex flex-1 flex-wrap items-center gap-2">
                                            <div className="grow text-xs font-medium">{codeWords(t.id)}</div>
                                            <Label className="text-xs">{tCommonLabel}</Label>
                                            <Input aria-label={tCommonLabel} className="h-8 w-40" value={t.label || ''} onChange={(e) => updateTabField(t.id, 'label', e.target.value)} />
                                            <Label className="text-xs">{tCommonRoute}</Label>
                                            <Input aria-label={tCommonRoute} className="h-8 w-56" value={t.route || ''} onChange={(e) => updateTabField(t.id, 'route', e.target.value)} />
                                            <Label className="text-xs">{tCommonVisible}</Label>
                                            <Switch aria-label={`${tCommonVisible}: ${t.label || t.id}`} checked={t.visible} onCheckedChange={(v) => updateTabField(t.id, 'visible', v)} />
                                            {t.isCustom && (
                                                <Button type="button" size="sm" variant="destructive" onClick={() => removeTab(t.id)}>
                                                    {tSidebarRemoveTab}
                                                </Button>
                                            )}
                                        </div>
                                    </div>
                                    <div className="ml-8 space-y-2">
                                        <div className="flex items-center justify-between">
                                            <div className="text-2xs font-medium text-neutral-600">{tSidebarSubTabs}</div>
                                            <Button type="button" size="sm" variant="secondary" onClick={() => addSubTab(t.id)}>{tSidebarAddSubTab}</Button>
                                        </div>
                                        {(() => {
                                            const sortedSubs = (t.subTabs || []).slice().sort((a, b) => (a.order || 0) - (b.order || 0));
                                            return sortedSubs.map((s, subIdx) => (
                                                <div key={s.id} className="flex items-center gap-2 rounded border p-2">
                                                    <div className="flex flex-col items-center gap-0.5">
                                                        <Button title={actionName('moveUp')} variant="ghost" size="icon" className="h-5 w-5" disabled={subIdx === 0} onClick={() => moveSubTab(t.id, s.id, 'up')}>
                                                            <ArrowUp className="h-3 w-3" />
                                                        </Button>
                                                        <span className="text-2xs text-muted-foreground">{subIdx + 1}</span>
                                                        <Button title={actionName('moveDown')} variant="ghost" size="icon" className="h-5 w-5" disabled={subIdx === sortedSubs.length - 1} onClick={() => moveSubTab(t.id, s.id, 'down')}>
                                                            <ArrowDown className="h-3 w-3" />
                                                        </Button>
                                                    </div>
                                                    <div className="flex flex-1 flex-wrap items-center gap-2">
                                                        <div className="grow text-2xs font-medium">{codeWords(s.id)}</div>
                                                        <Label className="text-xs">{tCommonLabel}</Label>
                                                        <Input aria-label={tCommonLabel} className="h-8 w-36" value={s.label || ''} onChange={(e) => {
                                                            const tabs = settings.sidebar.tabs.map((tab) => {
                                                                if (tab.id !== t.id) return tab;
                                                                const subTabs = (tab.subTabs || []).map((sub) => sub.id === s.id ? { ...sub, label: e.target.value } : sub);
                                                                return { ...tab, subTabs };
                                                            });
                                                            update('sidebar', { ...settings.sidebar, tabs });
                                                        }} />
                                                        <Label className="text-xs">{tCommonRoute}</Label>
                                                        <Input aria-label={tCommonRoute} className="h-8 w-56" value={s.route} onChange={(e) => {
                                                            const tabs = settings.sidebar.tabs.map((tab) => {
                                                                if (tab.id !== t.id) return tab;
                                                                const subTabs = (tab.subTabs || []).map((sub) => sub.id === s.id ? { ...sub, route: e.target.value } : sub);
                                                                return { ...tab, subTabs };
                                                            });
                                                            update('sidebar', { ...settings.sidebar, tabs });
                                                        }} />
                                                        <Label className="text-xs">{tCommonVisible}</Label>
                                                        <Switch aria-label={`${tCommonVisible}: ${s.label || s.id}`} checked={s.visible} onCheckedChange={(v) => {
                                                            const tabs = settings.sidebar.tabs.map((tab) => {
                                                                if (tab.id !== t.id) return tab;
                                                                const subTabs = (tab.subTabs || []).map((sub) => sub.id === s.id ? { ...sub, visible: v } : sub);
                                                                return { ...tab, subTabs };
                                                            });
                                                            update('sidebar', { ...settings.sidebar, tabs });
                                                        }} />
                                                        {s.id.startsWith('custom-sub-') && (
                                                            <Button type="button" size="sm" variant="destructive" onClick={() => removeSubTab(t.id, s.id)}>{tCommonRemove}</Button>
                                                        )}
                                                    </div>
                                                </div>
                                            ));
                                        })()}
                                    </div>
                                </div>
                            ));
                        })()}
                    </div>
                </SectionCard>

            <SectionCard
                id="sd-ui"
                title={t('ui.cardTitle')}
                description={t('ui.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <p className="text-xs text-neutral-500">{t('ui.movedToTheme')}</p>
                    <Button variant="outline" size="sm" onClick={() => jumpToCard('sd-theme')}>
                        {t('ui.openTheme')}
                    </Button>
                </SectionCard>

            <Card id="sd-widgets" className="scroll-mt-24 transition-shadow">
                <CardHeader>
                    <CardTitle>{t('widgets.cardTitle')}</CardTitle>
                    <CardDescription>{t('widgets.cardDescription')}</CardDescription>
                </CardHeader>
                {/* A published learner home owns the dashboard: the list is set
                    aside so two editors never fight over one home. */}
                {learnerHomeLive ? (
                    <div className="p-4 pt-0">
                        <LearnerHomeManagedNotice />
                    </div>
                ) : (
                <div className="space-y-2 p-4 pt-0">
                    <div className="mb-3 flex items-center gap-2">
                        <Button
                            type="button"
                            onClick={addCustomWidget}
                            size="sm"
                            variant="secondary"
                        >
                            {t('widgets.addCustom')}
                        </Button>
                    </div>
                    {(() => {
                        const sorted = widgetRows(settings.dashboard.widgets);
                        return sorted.map((w, idx) => {
                            // Find the original index in the unsorted array for updates
                            const origIdx = settings.dashboard.widgets.indexOf(w);
                            return (
                                <div
                                    key={w.id}
                                    className="flex items-center gap-2 rounded border p-2"
                                >
                                    <div className="flex flex-col items-center gap-0.5">
                                        <Button title={actionName('moveUp')} variant="ghost" size="icon" className="h-6 w-6" disabled={idx === 0} onClick={() => moveWidget(idx, 'up')}>
                                            <ArrowUp className="h-3 w-3" />
                                        </Button>
                                        <span className="text-xs text-muted-foreground">{idx + 1}</span>
                                        <Button title={actionName('moveDown')} variant="ghost" size="icon" className="h-6 w-6" disabled={idx === sorted.length - 1} onClick={() => moveWidget(idx, 'down')}>
                                            <ArrowDown className="h-3 w-3" />
                                        </Button>
                                    </div>
                                    <div className="flex flex-1 flex-wrap items-center gap-2">
                                        <div className="grow text-xs font-medium">
                                            {(isCustomWidget(w) ? WIDGET_LABELS.custom : WIDGET_LABELS[w.id]) ?? w.id}
                                            {w.isCustom && w.title ? `: ${w.title}` : ''}
                                        </div>
                                        {isCustomWidget(w) && (
                                            <>
                                                <Label className="text-xs">{t('common.title')}</Label>
                                                <Input className="h-8 w-40" value={w.title || ''} onChange={(e) => {
                                                    const widgets = settings.dashboard.widgets.map((x, i) => i === origIdx ? { ...x, title: e.target.value } : x);
                                                    update('dashboard', { widgets });
                                                }} />
                                                <Label className="text-xs">{t('widgets.subTitle')}</Label>
                                                <Input className="h-8 w-48" value={w.subTitle || ''} onChange={(e) => {
                                                    const widgets = settings.dashboard.widgets.map((x, i) => i === origIdx ? { ...x, subTitle: e.target.value } : x);
                                                    update('dashboard', { widgets });
                                                }} />
                                                <Label className="text-xs">{t('common.link')}</Label>
                                                <Input className="h-8 w-56" placeholder={t('widgets.linkPlaceholder')} value={w.link || ''} onChange={(e) => {
                                                    const widgets = settings.dashboard.widgets.map((x, i) => i === origIdx ? { ...x, link: e.target.value } : x);
                                                    update('dashboard', { widgets });
                                                }} />
                                            </>
                                        )}
                                        <Label className="text-xs">{t('common.visible')}</Label>
                                        <Switch aria-label={t('common.title')}
                                            checked={w.visible}
                                            onCheckedChange={(v) => {
                                                const widgets = settings.dashboard.widgets.map((x, i) => i === origIdx ? { ...x, visible: v } : x);
                                                update('dashboard', { widgets });
                                            }}
                                        />
                                        {isCustomWidget(w) && (
                                            <Button type="button" size="sm" variant="destructive" onClick={() => removeWidgetAt(origIdx)}>{t('common.remove')}</Button>
                                        )}
                                    </div>
                                </div>
                            );
                        });
                    })()}
                </div>
                )}
            </Card>
            </section>

            <section id="grp-account" className="space-y-6">
            <SectionJumpChips sectionId="grp-account" onJump={jumpToCard} />
            <SectionCard
                id="sd-login"
                title={t('loginSignup.cardTitle')}
                description={t('loginSignup.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <div className="flex items-center gap-2 pb-2 border-b">
                        <Switch aria-label={t('loginSignup.signupEnabled')}
                            checked={settings.signup.enabled ?? true}
                            onCheckedChange={(v) =>
                                update('signup', { ...settings.signup, enabled: v })
                            }
                        />
                        <Label className="text-xs font-semibold">{t('loginSignup.signupEnabled')}</Label>
                        <span className="text-2xs text-muted-foreground">
                            {t('loginSignup.masterToggleHint')}
                        </span>
                    </div>
                    <div className="flex flex-wrap items-center gap-3">
                        {(
                            ['google', 'github', 'usernamePassword', 'emailOtp', 'phoneOtp'] as const
                        ).map(
                            (p) => (
                                <div key={p} className="flex items-center justify-between gap-4">
                                    <Label className="text-xs">{p}</Label>
                                    <Switch aria-label={t('loginSignup.signupEnabled')}
                                        checked={settings.signup.providers[p]}
                                        onCheckedChange={(v) =>
                                            update('signup', {
                                                ...settings.signup,
                                                providers: { ...settings.signup.providers, [p]: v },
                                            })
                                        }
                                    />
                                </div>
                            )
                        )}
                    </div>
                    {settings.signup.providers.phoneOtp && (
                        <p className="text-2xs text-muted-foreground">
                            {t('loginSignup.phoneOtpHint')}
                        </p>
                    )}
                    <div className="flex flex-wrap items-center gap-3">
                        <Label className="text-xs">{t('loginSignup.defaultProvider')}</Label>
                        <Select
                            value={settings.signup.providers.defaultProvider}
                            onValueChange={(v: string) =>
                                update('signup', {
                                    ...settings.signup,
                                    providers: {
                                        ...settings.signup.providers,
                                        defaultProvider: v as StudentDefaultProvider,
                                    },
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('loginSignup.defaultProvider')} className="h-8 w-40 text-xs">
                                <SelectValue placeholder={t('loginSignup.selectProvider')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="google">google</SelectItem>
                                <SelectItem value="github">github</SelectItem>
                                <SelectItem value="usernamePassword">usernamePassword</SelectItem>
                                <SelectItem value="emailOtp">emailOtp</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    {/* Username / Password strategies */}
                    <UsernameStrategyFields
                        signup={settings.signup}
                        onChange={(signup) => update('signup', signup)}
                    />
                    <div className="flex flex-wrap items-center gap-3">
                        <Label className="text-xs">{t('loginSignup.passwordStrategy')}</Label>
                        <Select
                            value={settings.signup.passwordStrategy}
                            onValueChange={(v) =>
                                update('signup', {
                                    ...settings.signup,
                                    passwordStrategy: v as PasswordStrategy,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('loginSignup.passwordStrategy')} className="h-8 w-48 text-xs">
                                <SelectValue placeholder={t('loginSignup.selectStrategy')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="manual">manual</SelectItem>
                                <SelectItem value="autoRandom">autoRandom</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="flex flex-wrap items-center gap-3">
                        <Label className="text-xs">{t('loginSignup.passwordDelivery')}</Label>
                        <Select
                            value={settings.signup.passwordDelivery}
                            onValueChange={(v) =>
                                update('signup', {
                                    ...settings.signup,
                                    passwordDelivery: v as PasswordDelivery,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('loginSignup.passwordDelivery')} className="h-8 w-48 text-xs">
                                <SelectValue placeholder={t('loginSignup.selectDeliveryMethod')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="showOnScreen">showOnScreen</SelectItem>
                                <SelectItem value="sendEmail">sendEmail</SelectItem>
                                <SelectItem value="none">none</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="flex flex-wrap items-center gap-3">
                        <Label className="text-xs">{t('loginSignup.catalogueHeaderAuth')}</Label>
                        <Select
                            value={settings.signup.presentation ?? 'page'}
                            onValueChange={(v) =>
                                update('signup', {
                                    ...settings.signup,
                                    presentation: v as StudentAuthPresentation,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('loginSignup.catalogueHeaderAuth')} className="h-8 w-48 text-xs">
                                <SelectValue placeholder={t('loginSignup.selectPresentation')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="page">{t('loginSignup.presentationPage')}</SelectItem>
                                <SelectItem value="modal">{t('loginSignup.presentationModal')}</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="flex items-center gap-2">
                        <Switch aria-label={t('loginSignup.loginPageAsModal')}
                            checked={settings.signup.loginPageAsModal ?? false}
                            onCheckedChange={(v) =>
                                update('signup', { ...settings.signup, loginPageAsModal: v })
                            }
                        />
                        <Label className="text-xs">{t('loginSignup.loginPageAsModal')}</Label>
                        <span className="text-2xs text-muted-foreground">
                            {t('loginSignup.loginPageAsModalHint')}
                        </span>
                    </div>
                </SectionCard>

            <div id="sd-sessions" className="scroll-mt-24 transition-shadow">
                <MaxActiveSessionsSetting />
            </div>
            </section>

            <section id="grp-profile" className="space-y-6">
            <SectionJumpChips sectionId="grp-profile" onJump={jumpToCard} />
            <SectionCard
                id="sd-permissions"
                title={t('permissions.cardTitle')}
                description={t('permissions.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    {(
                        [
                            'canViewProfile',
                            'canEditProfile',
                            'canDeleteProfile',
                            'canViewFiles',
                            'canViewReports',
                        ] as const
                    ).map((k) => (
                        <div key={k} className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{k}</Label>
                            <Switch aria-label={t('profilePage.showMembershipStatus')}
                                checked={settings.permissions[k]}
                                onCheckedChange={(v) =>
                                    update('permissions', { ...settings.permissions, [k]: v })
                                }
                            />
                        </div>
                    ))}
                </SectionCard>

            <SectionCard
                id="sd-profile"
                title={t('profilePage.cardTitle')}
                description={t('profilePage.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">
                            {t('profilePage.showMembershipStatus')}
                        </Label>
                        <Switch aria-label={t('profilePage.showMembershipStatus')}
                            checked={settings.profile.showMembershipStatus}
                            onCheckedChange={(v) =>
                                update('profile', {
                                    ...settings.profile,
                                    showMembershipStatus: v,
                                })
                            }
                        />
                    </div>
                    {PROFILE_CARD_TOGGLES.map((key) => (
                        <div key={key} className="flex items-center justify-between gap-4">
                            <Label className="text-xs">
                                {t(`profilePage.${key}`)}
                            </Label>
                            <Switch aria-label={t(`profilePage.${key}`)}
                                checked={settings.profile[key] ?? false}
                                onCheckedChange={(v) =>
                                    update('profile', {
                                        ...settings.profile,
                                        [key]: v,
                                    })
                                }
                            />
                        </div>
                    ))}
                </SectionCard>

            <SectionCard
                id="sd-fees"
                title={t('fees.cardTitle')}
                description={t('fees.cardDescription')}
                className="scroll-mt-24"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label htmlFor="sd-fees-visible" className="text-xs">
                            {t('fees.visible')}
                        </Label>
                        <Switch
                            id="sd-fees-visible"
                            checked={settings.fees.visible}
                            onCheckedChange={(v) =>
                                update('fees', { ...settings.fees, visible: v })
                            }
                        />
                    </div>
                </SectionCard>
            </section>

            <section id="grp-learning" className="space-y-6">
            <SectionJumpChips sectionId="grp-learning" onJump={jumpToCard} />
            <SectionCard
                id="sd-course-details"
                title={t('courseDetails.cardTitle')}
                description={t('courseDetails.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-3"
            >
                    {/* Page layout for learners who already own the course. Sits
                        first because "Content structure only" overrides most of
                        what follows for those learners. */}
                    <EnrolledLayoutPicker
                        value={settings.courseDetails.enrolledLayout ?? 'full'}
                        onChange={(v) =>
                            update('courseDetails', {
                                ...settings.courseDetails,
                                enrolledLayout: v,
                            })
                        }
                    />

                    {/* Card artwork fit. Sits with the layout because it only
                        affects the Content Structure cards that layout shows. */}
                    <div className="space-y-1 pb-4 border-b">
                        <Label className="text-sm font-semibold">
                            {t('courseDetails.contentCardArtwork')}
                        </Label>
                        <p className="max-w-prose text-xs text-muted-foreground">
                            {t('courseDetails.contentCardArtworkHint')}
                        </p>
                        <Select
                            value={settings.courseDetails.contentCardImageFit ?? 'cover'}
                            onValueChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    contentCardImageFit: v as ContentCardImageFit,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('courseDetails.contentCardArtwork')} className="mt-1 w-full max-w-xs">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="cover">
                                    {t('courseDetails.fitFill')}
                                </SelectItem>
                                <SelectItem value="contain">
                                    {t('courseDetails.fitContain')}
                                </SelectItem>
                            </SelectContent>
                        </Select>
                    </div>

                    {/* Tri-state in storage (unset = follow the page layout).
                        The switch shows the value in effect, so saving pins
                        whatever the admin can see. */}
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">
                            {t('courseDetails.chapterOpensFirstSlide')}
                        </Label>
                        <Switch aria-label={t('courseDetails.chapterOpensFirstSlide')}
                            checked={
                                settings.courseDetails.chapterOpensFirstSlide ??
                                (settings.courseDetails.enrolledLayout ?? 'full') ===
                                    'contentOnly'
                            }
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    chapterOpensFirstSlide: v,
                                })
                            }
                        />
                    </div>

                    {/* Tabs visibility */}
                    <div className="space-y-2">
                        {(() => {
                            const sorted = settings.courseDetails.tabs.slice().sort((a, b) => (a.order || 0) - (b.order || 0));
                            return sorted.map((t, idx) => (
                                <div key={t.id} className="flex items-center gap-2 rounded border p-2">
                                    <div className="flex flex-col items-center gap-0.5">
                                        <Button title={actionName('moveUp')} variant="ghost" size="icon" className="h-6 w-6" disabled={idx === 0} onClick={() => update('courseDetails', { ...settings.courseDetails, tabs: swapTabOrder(settings.courseDetails.tabs, t.id, 'up') })}>
                                            <ArrowUp className="h-3 w-3" />
                                        </Button>
                                        <span className="text-xs text-muted-foreground">{idx + 1}</span>
                                        <Button title={actionName('moveDown')} variant="ghost" size="icon" className="h-6 w-6" disabled={idx === sorted.length - 1} onClick={() => update('courseDetails', { ...settings.courseDetails, tabs: swapTabOrder(settings.courseDetails.tabs, t.id, 'down') })}>
                                            <ArrowDown className="h-3 w-3" />
                                        </Button>
                                    </div>
                                    <div className="grow text-xs font-medium">{codeWords(t.id)}</div>
                                    <Label className="text-xs">{tCommonVisible}</Label>
                                    <Switch aria-label={`${tCommonVisible}: ${codeWords(t.id)}`} checked={t.visible} onCheckedChange={(v) => {
                                        const tabs = settings.courseDetails.tabs.map((x) => x.id === t.id ? { ...x, visible: v } : x);
                                        update('courseDetails', { ...settings.courseDetails, tabs });
                                    }} />
                                </div>
                            ));
                        })()}
                    </div>

                    {/* Default tab select */}
                    <div className="flex items-center gap-2">
                        <Label className="text-xs">{t('common.defaultTab')}</Label>
                        <Select
                            value={settings.courseDetails.defaultTab}
                            onValueChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    defaultTab: v as StudentCourseDetailsTabId,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('common.defaultTab')} className="h-8 w-48 text-xs">
                                <SelectValue placeholder={t('common.selectDefaultTab')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="OUTLINE">{codeWords('OUTLINE')}</SelectItem>
                                <SelectItem value="CONTENT_STRUCTURE">{codeWords('CONTENT_STRUCTURE')}</SelectItem>
                                <SelectItem value="TEACHERS">{codeWords('TEACHERS')}</SelectItem>
                                <SelectItem value="ASSESSMENTS">{codeWords('ASSESSMENTS')}</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>

                    {/* Outline mode select */}
                    <div className="flex items-center gap-2">
                        <Label className="text-xs">{t('courseDetails.outlineMode')}</Label>
                        <Select
                            value={settings.courseDetails.outlineMode}
                            onValueChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    outlineMode: v as OutlineMode,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('courseDetails.outlineMode')} className="h-8 w-48 text-xs">
                                <SelectValue placeholder={t('courseDetails.selectMode')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="expanded">expanded</SelectItem>
                                <SelectItem value="collapsed">collapsed</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>

                    {/* Ratings & Reviews */}
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseDetails.ratingsReviewsVisible')}</Label>
                        <Switch aria-label={t('courseDetails.ratingsReviewsVisible')}
                            checked={settings.courseDetails.ratingsAndReviewsVisible}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    ratingsAndReviewsVisible: v,
                                })
                            }
                        />
                    </div>

                    {/* Hide author name on the course-details Course Overview panel */}
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseDetails.hideAuthorName')}</Label>
                        <Switch aria-label={t('courseDetails.hideAuthorName')}
                            checked={settings.courseDetails.hideAuthorName ?? false}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    hideAuthorName: v,
                                })
                            }
                        />
                    </div>

                    {/* Hide the whole Course Overview / Course Progress cards on the
                        course-details page. Named with the institute's Course term. */}
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">
                            {t('courseDetails.hideOverviewCard', {
                                course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                            })}
                        </Label>
                        <Switch aria-label={t('courseDetails.hideOverviewCard', {
                                course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                            })}
                            checked={settings.courseDetails.hideOverviewCard ?? false}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    hideOverviewCard: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">
                            {t('courseDetails.hideProgressCard', {
                                course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                            })}
                        </Label>
                        <Switch aria-label={t('courseDetails.hideProgressCard', {
                                course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                            })}
                            checked={settings.courseDetails.hideProgressCard ?? false}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    hideProgressCard: v,
                                })
                            }
                        />
                    </div>

                    {/* Off (default): the course page still shows the first author with
                        the profile the admin wrote (photo, subtitle, bio). On: the whole
                        roster. Learners never see email addresses either way. */}
                    <div className="space-y-1">
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.showTeachers')}</Label>
                            <Switch aria-label={t('courseDetails.showTeachers')}
                                checked={settings.courseDetails.showInstructors ?? false}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        showInstructors: v,
                                    })
                                }
                            />
                        </div>
                        <p className="max-w-prose text-xs text-muted-foreground">
                            {t('courseDetails.showTeachersHint')}
                        </p>
                    </div>

                    {/* General visibility toggles */}
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseDetails.showCourseConfiguration')}</Label>
                        <Switch aria-label={t('courseDetails.showCourseConfiguration')}
                            checked={settings.courseDetails.showCourseConfiguration}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    showCourseConfiguration: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseDetails.hideTags')}</Label>
                        <Switch aria-label={t('courseDetails.hideTags')}
                            checked={settings.courseDetails.hideTags ?? false}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    hideTags: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-start justify-between gap-4">
                        <div className="flex flex-col gap-0.5">
                            <Label className="text-xs">
                                {t('courseDetails.hideSlideTypeLabels')}
                            </Label>
                            <p className="max-w-prose text-xs text-muted-foreground">
                                {t('courseDetails.hideSlideTypeLabelsHint')}
                            </p>
                        </div>
                        <Switch aria-label={t('courseDetails.hideSlideTypeLabels')}
                            checked={settings.courseDetails.hideSlideTypeLabels ?? false}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    hideSlideTypeLabels: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseDetails.showCourseContentPrefixes')}</Label>
                        <Switch aria-label={t('courseDetails.showCourseContentPrefixes')}
                            checked={settings.courseDetails.showCourseContentPrefixes}
                            onCheckedChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    showCourseContentPrefixes: v,
                                })
                            }
                        />
                    </div>

                    {/* Course Overview / Slides View */}
                    <div className="flex flex-wrap items-center gap-4">
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.courseOverviewVisible')}</Label>
                            <Switch aria-label={t('courseDetails.courseOverviewVisible')}
                                checked={settings.courseDetails.courseOverview.visible}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        courseOverview: {
                                            ...settings.courseDetails.courseOverview,
                                            visible: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.showSlidesData')}</Label>
                            <Switch aria-label={t('courseDetails.showSlidesData')}
                                checked={settings.courseDetails.courseOverview.showSlidesData}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        courseOverview: {
                                            ...settings.courseDetails.courseOverview,
                                            showSlidesData: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.showLearningPath')}</Label>
                            <Switch aria-label={t('courseDetails.showLearningPath')}
                                checked={settings.courseDetails.slidesView.showLearningPath}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            showLearningPath: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.feedbackVisible')}</Label>
                            <Switch aria-label={t('courseDetails.feedbackVisible')}
                                checked={settings.courseDetails.slidesView.feedbackVisible}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            feedbackVisible: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">
                                {t('courseDetails.chapterCompleteBar')}
                            </Label>
                            <Switch aria-label={t('courseDetails.chapterCompleteBar')}
                                checked={
                                    settings.courseDetails.slidesView.chapterCompleteCta ??
                                    settings.courseDetails.slidesView.sidebarNavigation ===
                                        'hidden'
                                }
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            chapterCompleteCta: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">
                                {t('courseDetails.includeFeedbackInNav')}
                            </Label>
                            <Switch aria-label={t('courseDetails.includeFeedbackInNav')}
                                checked={
                                    settings.courseDetails.slidesView.feedbackInSlideNav ??
                                    settings.courseDetails.slidesView.sidebarNavigation !==
                                        'hidden'
                                }
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            feedbackInSlideNav: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        {/* Tri-state in storage (unset = follow the sidebar mode,
                            i.e. shown only in the sidebar-less viewer). The
                            switch renders the value actually in effect, so
                            saving pins whatever the admin can see. */}
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">
                                {t('courseDetails.markCompleteButton')}
                            </Label>
                            <Switch aria-label={t('courseDetails.markCompleteButton')}
                                checked={
                                    settings.courseDetails.slidesView.manualCompletion ??
                                    settings.courseDetails.slidesView.sidebarNavigation ===
                                        'hidden'
                                }
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            manualCompletion: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        {/* Tri-state in storage (unset = follow the sidebar mode),
                            but a switch can only show two. It renders the value
                            that is actually in effect, so saving simply pins
                            whatever the admin can see. */}
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">
                                {t('courseDetails.collapseAppSidebar')}
                            </Label>
                            <Switch aria-label={t('courseDetails.collapseAppSidebar')}
                                checked={
                                    settings.courseDetails.slidesView.collapseSidebarOnOpen ??
                                    settings.courseDetails.slidesView.sidebarNavigation ===
                                        'hidden'
                                }
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            collapseSidebarOnOpen: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.canAskDoubt')}</Label>
                            <Switch aria-label={t('courseDetails.canAskDoubt')}
                                checked={settings.courseDetails.slidesView.canAskDoubt}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            canAskDoubt: v,
                                        },
                                    })
                                }
                            />
                        </div>
                        <div className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t('courseDetails.canTakeNotes')}</Label>
                            <Switch aria-label={t('courseDetails.canTakeNotes')}
                                checked={settings.courseDetails.slidesView.canTakeNotes !== false}
                                onCheckedChange={(v) =>
                                    update('courseDetails', {
                                        ...settings.courseDetails,
                                        slidesView: {
                                            ...settings.courseDetails.slidesView,
                                            canTakeNotes: v,
                                        },
                                    })
                                }
                            />
                        </div>
                    </div>

                    <ReadAloudFields
                        value={settings.readAloud}
                        onChange={(v) => update('readAloud', v)}
                    />

                    {/* When the feedback slide is offered. Asking after every
                        chapter suits a short course and fatigues a long one, so
                        the cadence is the institute's call. */}
                    <div className="flex items-center gap-2">
                        <Label className="text-xs">{t('courseDetails.askFeedbackAfter')}</Label>
                        <Select
                            value={settings.courseDetails.slidesView.feedbackTrigger ?? 'CHAPTER'}
                            onValueChange={(v) =>
                                update('courseDetails', {
                                    ...settings.courseDetails,
                                    slidesView: {
                                        ...settings.courseDetails.slidesView,
                                        feedbackTrigger: v as FeedbackTrigger,
                                    },
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('courseDetails.askFeedbackAfter')} className="h-8 w-56 text-xs">
                                <SelectValue placeholder={t('courseDetails.selectWhen')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="CHAPTER">{t('courseDetails.everyChapter')}</SelectItem>
                                <SelectItem value="MODULE">{t('courseDetails.everyModule')}</SelectItem>
                                <SelectItem value="SUBJECT">{t('courseDetails.everySubject')}</SelectItem>
                                <SelectItem value="COURSE">{t('courseDetails.courseCompletionOnly')}</SelectItem>
                                <SelectItem value="NEVER">{t('courseDetails.neverButtonOnly')}</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>

                    {/* ── Sidebar content navigation picker ─────────────────
                        Two visual options for how the learner navigates inside
                        the slide viewer. The cards double as a live preview so
                        the admin can see at a glance what each mode looks like
                        without switching accounts to test. */}
                    <SidebarNavigationPicker
                        value={
                            settings.courseDetails.slidesView.sidebarNavigation ??
                            'breadcrumb'
                        }
                        onChange={(v) =>
                            update('courseDetails', {
                                ...settings.courseDetails,
                                slidesView: {
                                    ...settings.courseDetails.slidesView,
                                    sidebarNavigation: v,
                                },
                            })
                        }
                    />
                </SectionCard>

            <SectionCard
                id="sd-all-courses"
                title={t('allCourses.cardTitle')}
                description={t('allCourses.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-3"
            >
                    {/* Tabs visibility — built-in and custom, in one order */}
                    <div className="space-y-2">
                        {sortedCourseTabs(settings.allCourses).map((tab, idx, sorted) => (
                            <div key={tab.id} className="flex items-start gap-2 rounded border p-2">
                                <div className="flex flex-col items-center gap-0.5">
                                    <Button title={actionName('moveUp')} variant="ghost" size="icon" className="h-6 w-6" disabled={idx === 0} onClick={() => moveCourseTab(tab.id, 'up')}>
                                        <ArrowUp className="h-3 w-3" />
                                    </Button>
                                    <span className="text-xs text-muted-foreground">{idx + 1}</span>
                                    <Button title={actionName('moveDown')} variant="ghost" size="icon" className="h-6 w-6" disabled={idx === sorted.length - 1} onClick={() => moveCourseTab(tab.id, 'down')}>
                                        <ArrowDown className="h-3 w-3" />
                                    </Button>
                                </div>
                                {tab.isCustom ? (
                                    <div className="flex flex-1 flex-col gap-2">
                                        <div className="flex flex-wrap items-center gap-2">
                                            <Label className="text-xs">{tCommonLabel}</Label>
                                            <Input
                                                className="h-8 w-48"
                                                value={tab.label}
                                                placeholder={t('allCourses.customTabLabelPlaceholder')}
                                                onChange={(e) => updateCustomCourseTab(tab.id, { label: e.target.value })}
                                            />
                                            <div className="grow" />
                                            <Label className="text-xs">{tCommonVisible}</Label>
                                            <Switch aria-label={`${tCommonVisible}: ${tab.label}`} checked={tab.visible} onCheckedChange={(v) => updateCustomCourseTab(tab.id, { visible: v })} />
                                            <Button type="button" size="sm" variant="destructive" onClick={() => removeCustomCourseTab(tab.id)}>
                                                {tCommonRemove}
                                            </Button>
                                        </div>
                                        <div className="flex flex-wrap items-center gap-2">
                                            <Label className="text-xs">{t('allCourses.customTabType')}</Label>
                                            <Select
                                                value={tab.type ?? 'TAG'}
                                                onValueChange={(v) =>
                                                    updateCustomCourseTab(tab.id, { type: v as StudentAllCoursesCustomTabType })
                                                }
                                            >
                                                <SelectTrigger aria-label={t('allCourses.customTabType')} className="h-8 w-64 text-xs">
                                                    <SelectValue />
                                                </SelectTrigger>
                                                <SelectContent>
                                                    {CUSTOM_TAB_TYPES.map((type) => (
                                                        <SelectItem key={type} value={type}>
                                                            {t(`allCourses.customTabTypes.${type}`)}
                                                        </SelectItem>
                                                    ))}
                                                </SelectContent>
                                            </Select>
                                        </div>
                                        <div className="flex flex-col gap-1">
                                            {(tab.type ?? 'TAG') === 'TAG' && (
                                                <>
                                                    <Label className="text-xs">{t('allCourses.customTabTags')}</Label>
                                                    <MultiSelect
                                                        // Keep saved tags pickable even if no course carries them any more.
                                                        options={[
                                                            ...courseTagOptions,
                                                            ...tab.tags
                                                                .filter((tag) => !courseTagOptions.some((o) => o.value === tag))
                                                                .map((tag) => ({ label: tag, value: tag })),
                                                        ]}
                                                        selected={tab.tags}
                                                        onChange={(tags) => updateCustomCourseTab(tab.id, { tags })}
                                                        placeholder={t('allCourses.customTabTagsPlaceholder')}
                                                        className="max-w-md"
                                                    />
                                                </>
                                            )}
                                            {tab.type === 'COURSES' && (
                                                <>
                                                    <Label className="text-xs">{t('allCourses.customTabCourses')}</Label>
                                                    <MultiSelect
                                                        options={[
                                                            ...courseOptions,
                                                            ...(tab.courseIds ?? [])
                                                                .filter((id) => !courseOptions.some((o) => o.value === id))
                                                                .map((id) => ({ label: id, value: id })),
                                                        ]}
                                                        selected={tab.courseIds ?? []}
                                                        onChange={(courseIds) => updateCustomCourseTab(tab.id, { courseIds })}
                                                        placeholder={t('allCourses.customTabCoursesPlaceholder')}
                                                        className="max-w-md"
                                                    />
                                                </>
                                            )}
                                            {tab.type === 'PRODUCT_PAGES' && (
                                                <>
                                                    <Label className="text-xs">{t('allCourses.customTabProductPages')}</Label>
                                                    <MultiSelect
                                                        options={[
                                                            ...productPageOptions,
                                                            ...(tab.productPages ?? [])
                                                                .filter((p) => !productPageOptions.some((o) => o.value === p.code))
                                                                .map((p) => ({ label: p.name, value: p.code })),
                                                        ]}
                                                        selected={(tab.productPages ?? []).map((p) => p.code)}
                                                        onChange={(codes) =>
                                                            updateCustomCourseTab(tab.id, {
                                                                productPages: codes.map((code) => ({
                                                                    code,
                                                                    name:
                                                                        productPageOptions.find((o) => o.value === code)?.label ??
                                                                        (tab.productPages ?? []).find((p) => p.code === code)?.name ??
                                                                        code,
                                                                })),
                                                            })
                                                        }
                                                        placeholder={
                                                            productPagesQuery.isLoading
                                                                ? t('loading')
                                                                : t('allCourses.customTabProductPagesPlaceholder')
                                                        }
                                                        className="max-w-md"
                                                    />
                                                </>
                                            )}
                                            <p className="text-xs text-muted-foreground">
                                                {t(`allCourses.customTabTypeHints.${tab.type ?? 'TAG'}`)}
                                            </p>
                                            {isCustomTabIncomplete(tab) && (
                                                <p className="text-xs text-warning-600">{t('allCourses.customTabIncomplete')}</p>
                                            )}
                                        </div>
                                    </div>
                                ) : (
                                    <div className="flex flex-1 items-center gap-2 self-center">
                                        <div className="grow text-xs font-medium">{codeWords(tab.id)}</div>
                                        <Label className="text-xs">{tCommonVisible}</Label>
                                        <Switch aria-label={`${tCommonVisible}: ${codeWords(tab.id)}`} checked={tab.visible} onCheckedChange={(v) => {
                                            const tabs = settings.allCourses.tabs.map((x) => x.id === tab.id ? { ...x, visible: v } : x);
                                            update('allCourses', { ...settings.allCourses, tabs });
                                        }} />
                                    </div>
                                )}
                            </div>
                        ))}
                        <Button type="button" size="sm" variant="outline" onClick={addCustomCourseTab}>
                            {t('allCourses.addCustomTab')}
                        </Button>
                        {courseTagOptions.length === 0 &&
                            (settings.allCourses.customTabs ?? []).some((tab) => (tab.type ?? 'TAG') === 'TAG') && (
                            <p className="text-xs text-muted-foreground">{t('allCourses.customTabNoTags')}</p>
                        )}
                    </div>

                    {/* Default tab select */}
                    <div className="flex items-center gap-2">
                        <Label className="text-xs">{t('common.defaultTab')}</Label>
                        <Select
                            value={settings.allCourses.defaultTab}
                            onValueChange={(v) =>
                                update('allCourses', {
                                    ...settings.allCourses,
                                    defaultTab: v as StudentAllCoursesTabId,
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('common.defaultTab')} className="h-8 w-48 text-xs">
                                <SelectValue placeholder={t('common.selectDefaultTab')} />
                            </SelectTrigger>
                            <SelectContent>
                                <SelectItem value="InProgress">InProgress</SelectItem>
                                <SelectItem value="Completed">Completed</SelectItem>
                                <SelectItem value="AllCourses">AllCourses</SelectItem>
                            </SelectContent>
                        </Select>
                    </div>

                    {/* Hide instructor name on each course card in the list */}
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('allCourses.hideInstructorName')}</Label>
                        <Switch aria-label={t('allCourses.hideInstructorName')}
                            checked={settings.allCourses.hideInstructorName ?? false}
                            onCheckedChange={(v) =>
                                update('allCourses', {
                                    ...settings.allCourses,
                                    hideInstructorName: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center gap-2">
                        <Label className="text-xs">{t('allCourses.pageSize')}</Label>
                        <Select
                            value={String(settings.allCourses.pageSize ?? 10)}
                            onValueChange={(v) =>
                                update('allCourses', {
                                    ...settings.allCourses,
                                    pageSize: Number(v),
                                })
                            }
                        >
                            <SelectTrigger aria-label={t('allCourses.pageSize')} className="h-8 w-24 text-xs">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                {[10, 20, 30, 50].map((n) => (
                                    <SelectItem key={n} value={String(n)}>
                                        {n}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('allCourses.showAllEnrolledOnDashboard')}</Label>
                        <Switch aria-label={t('allCourses.showAllEnrolledOnDashboard')}
                            checked={settings.allCourses.showAllEnrolledOnDashboard ?? false}
                            onCheckedChange={(v) =>
                                update('allCourses', {
                                    ...settings.allCourses,
                                    showAllEnrolledOnDashboard: v,
                                })
                            }
                        />
                    </div>
                </SectionCard>

            {/* The Certificates card lived here as a second copy of the enable
                flag and completion threshold, editable on a different page from
                the certificate template. The two could disagree, and only this
                copy was honoured by the learner app. Certificate Settings is now
                the single source of truth — enablement, threshold, template and
                numbering, plus per-course overrides. */}

            <SectionCard
                id="sd-live-classes"
                title={t('liveClasses.cardTitle')}
                description={t('liveClasses.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('liveClasses.showUpcomingList')}</Label>
                        <Switch aria-label={t('liveClasses.showUpcomingList')}
                            checked={settings.liveClasses.showUpcomingList}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showUpcomingList: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('liveClasses.showPastSessions')}</Label>
                        <Switch aria-label={t('liveClasses.showPastSessions')}
                            checked={settings.liveClasses.showPastSessions}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showPastSessions: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('liveClasses.showRecordings')}</Label>
                        <Switch aria-label={t('liveClasses.showRecordings')}
                            checked={settings.liveClasses.showRecordings}
                            disabled={!settings.liveClasses.showPastSessions}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showRecordings: v,
                                })
                            }
                        />
                    </div>
                    <div className="ms-8 flex items-start justify-between gap-4">
                        <div className="flex flex-col gap-0.5">
                            <Label className="text-xs">
                                {t('liveClasses.recordingsAttendedOnly')}
                            </Label>
                            <p className="text-xs text-muted-foreground">
                                {t('liveClasses.recordingsAttendedOnlyHint')}
                            </p>
                        </div>
                        <Switch aria-label={t('liveClasses.recordingsAttendedOnly')}
                            checked={settings.liveClasses.recordingsAttendedOnly}
                            disabled={
                                !settings.liveClasses.showPastSessions ||
                                !settings.liveClasses.showRecordings
                            }
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    recordingsAttendedOnly: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('liveClasses.showAttendance')}</Label>
                        <Switch aria-label={t('liveClasses.showAttendance')}
                            checked={settings.liveClasses.showAttendance}
                            disabled={!settings.liveClasses.showPastSessions}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showAttendance: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('liveClasses.showActivityStats')}</Label>
                        <Switch aria-label={t('liveClasses.showActivityStats')}
                            checked={settings.liveClasses.showActivityStats}
                            disabled={!settings.liveClasses.showPastSessions}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showActivityStats: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('liveClasses.showClassMaterials')}</Label>
                        <Switch aria-label={t('liveClasses.showClassMaterials')}
                            checked={settings.liveClasses.showClassMaterials}
                            disabled={!settings.liveClasses.showPastSessions}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showClassMaterials: v,
                                })
                            }
                        />
                    </div>
                    {/* Independent of Past Sessions: also governs the live/upcoming list. */}
                    <div className="flex items-start border-t pt-3 justify-between gap-4">
                        <div className="space-y-0.5">
                            <Label className="text-xs">
                                {t('liveClasses.showUnassignedPublicSessions')}
                            </Label>
                            <p className="text-xs text-muted-foreground">
                                {t('liveClasses.showUnassignedPublicSessionsHint')}
                            </p>
                        </div>
                        <Switch aria-label={t('liveClasses.showUnassignedPublicSessions')}
                            checked={settings.liveClasses.showUnassignedPublicSessions}
                            onCheckedChange={(v) =>
                                update('liveClasses', {
                                    ...settings.liveClasses,
                                    showUnassignedPublicSessions: v,
                                })
                            }
                        />
                    </div>
                </SectionCard>

            <SectionCard
                id="sd-tutorials"
                title={t('tutorials.cardTitle')}
                description={t('tutorials.cardDescription', {
                    learnerPlural: getTerminologyPlural(
                        RoleTerms.Learner,
                        SystemTerms.Learner
                    ).toLowerCase(),
                })}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('tutorials.enableGuided')}</Label>
                        <Switch aria-label={t('tutorials.enableGuided')}
                            checked={settings.tutorials.enabled}
                            onCheckedChange={(v) =>
                                update('tutorials', {
                                    ...settings.tutorials,
                                    enabled: v,
                                })
                            }
                        />
                    </div>
                    {settings.tutorials.enabled && (
                        <div className="space-y-2 border-t pt-3">
                            <div className="text-xs font-medium text-muted-foreground">
                                {t('tutorials.availableTours')}
                            </div>
                            {getLearnerTourOptions().map((tour) => (
                                <div key={tour.key} className="flex items-start gap-2">
                                    <Checkbox aria-label={tour.label}
                                        id={`tour-${tour.key}`}
                                        checked={settings.tutorials.enabledTours.includes(tour.key)}
                                        onCheckedChange={(checked) => {
                                            const next = new Set(settings.tutorials.enabledTours);
                                            if (checked) next.add(tour.key);
                                            else next.delete(tour.key);
                                            update('tutorials', {
                                                ...settings.tutorials,
                                                // Keep canonical registry order regardless of click order
                                                enabledTours: LEARNER_TOUR_KEYS.filter((k) =>
                                                    next.has(k)
                                                ),
                                            });
                                        }}
                                    />
                                    <div className="grid gap-0.5">
                                        <Label
                                            htmlFor={`tour-${tour.key}`}
                                            className="text-xs font-medium"
                                        >
                                            {tour.label}
                                        </Label>
                                        <p className="text-xs text-muted-foreground">
                                            {tour.description}
                                        </p>
                                    </div>
                                </div>
                            ))}
                        </div>
                    )}
                    {settings.tutorials.enabled && (
                        <div className="space-y-3 border-t pt-3">
                            <div className="flex items-center justify-between gap-4">
                                <div className="grid gap-0.5">
                                    <Label className="text-xs">{t('tutorials.pdfGuideLabel')}</Label>
                                    <p className="text-xs text-muted-foreground">
                                        {t('tutorials.pdfGuideHint', {
                                            learnerPlural: getTerminologyPlural(
                                                RoleTerms.Learner,
                                                SystemTerms.Learner
                                            ).toLowerCase(),
                                        })}
                                    </p>
                                </div>
                                <Switch aria-label={t('tutorials.pdfGuideLabel')}
                                    checked={settings.tutorials.pdfGuideEnabled}
                                    onCheckedChange={(v) =>
                                        update('tutorials', {
                                            ...settings.tutorials,
                                            pdfGuideEnabled: v,
                                        })
                                    }
                                />
                            </div>
                            <Button
                                type="button"
                                variant="outline"
                                size="sm"
                                disabled={
                                    downloadingGuide ||
                                    settings.tutorials.enabledTours.length === 0
                                }
                                onClick={async () => {
                                    setDownloadingGuide(true);
                                    try {
                                        await downloadTutorialGuidePdf(
                                            settings.tutorials.enabledTours
                                        );
                                    } catch (error) {
                                        console.error(
                                            'Error downloading tutorial guide PDF:',
                                            error
                                        );
                                        toast.error(t('tutorials.pdfGuideError'));
                                    } finally {
                                        setDownloadingGuide(false);
                                    }
                                }}
                                className="gap-2"
                            >
                                {downloadingGuide ? (
                                    <CircleNotch className="size-4 animate-spin" />
                                ) : (
                                    <FilePdf className="size-4" />
                                )}
                                {downloadingGuide
                                    ? t('tutorials.generating')
                                    : t('tutorials.downloadGuideButton')}
                            </Button>
                        </div>
                    )}
                </SectionCard>

            <SectionCard
                id="sd-concentration"
                title={t('concentration.cardTitle')}
                description={t('concentration.cardDescription', {
                    learnerPlural: getTerminologyPlural(
                        RoleTerms.Learner,
                        SystemTerms.Learner
                    ).toLowerCase(),
                })}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('concentration.enableFocusCheck')}</Label>
                        <Switch aria-label={t('concentration.enableFocusCheck')}
                            checked={settings.concentration.enabled}
                            onCheckedChange={(v) =>
                                update('concentration', {
                                    ...settings.concentration,
                                    enabled: v,
                                })
                            }
                        />
                    </div>
                    {settings.concentration.enabled && (
                        <div className="flex flex-wrap items-end gap-4 border-t pt-3">
                            <div className="space-y-1">
                                <Label className="text-caption text-neutral-600">
                                    {t('concentration.minMinutes')}
                                </Label>
                                <Input aria-label={t('concentration.minMinutes')}
                                    type="number"
                                    min={1}
                                    max={120}
                                    className="h-8 w-24"
                                    value={settings.concentration.frequency.min_minutes}
                                    onChange={(e) => {
                                        // The learner app picks a random gap in
                                        // [min, max]; an inverted range silently
                                        // reverses it, so drag max along instead.
                                        const min = Number(e.target.value) || 1;
                                        update('concentration', {
                                            ...settings.concentration,
                                            frequency: {
                                                min_minutes: min,
                                                max_minutes: Math.max(
                                                    min,
                                                    settings.concentration.frequency.max_minutes
                                                ),
                                            },
                                        });
                                    }}
                                />
                            </div>
                            <div className="space-y-1">
                                <Label className="text-caption text-neutral-600">
                                    {t('concentration.maxMinutes')}
                                </Label>
                                <Input aria-label={t('concentration.maxMinutes')}
                                    type="number"
                                    min={1}
                                    max={120}
                                    className="h-8 w-24"
                                    value={settings.concentration.frequency.max_minutes}
                                    onChange={(e) => {
                                        const max = Number(e.target.value) || 1;
                                        update('concentration', {
                                            ...settings.concentration,
                                            frequency: {
                                                min_minutes: Math.min(
                                                    max,
                                                    settings.concentration.frequency.min_minutes
                                                ),
                                                max_minutes: max,
                                            },
                                        });
                                    }}
                                />
                            </div>
                            <p className="text-xs text-muted-foreground">
                                {t('concentration.frequencyHint')}
                            </p>
                        </div>
                    )}
                </SectionCard>

            <SectionCard
                id="sd-course-settings"
                title={t('courseSettings.cardTitle')}
                description={t('courseSettings.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-3"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseSettings.moveOnlyOnCorrect')}</Label>
                        <Switch aria-label={t('courseSettings.moveOnlyOnCorrect')}
                            checked={settings.courseSettings.quiz.moveOnlyOnCorrectAnswer}
                            onCheckedChange={(v) =>
                                update('courseSettings', {
                                    ...settings.courseSettings,
                                    quiz: {
                                        ...settings.courseSettings.quiz,
                                        moveOnlyOnCorrectAnswer: v,
                                    },
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseSettings.celebrateOnComplete')}</Label>
                        <Switch aria-label={t('courseSettings.celebrateOnComplete')}
                            checked={settings.courseSettings.quiz.celebrateOnQuizComplete}
                            onCheckedChange={(v) =>
                                update('courseSettings', {
                                    ...settings.courseSettings,
                                    quiz: {
                                        ...settings.courseSettings.quiz,
                                        celebrateOnQuizComplete: v,
                                    },
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('courseSettings.showReportAndAnswers')}</Label>
                        <Switch aria-label={t('courseSettings.showReportAndAnswers')}
                            checked={settings.courseSettings.quiz.showReportAndCorrectAnswers}
                            onCheckedChange={(v) =>
                                update('courseSettings', {
                                    ...settings.courseSettings,
                                    quiz: {
                                        ...settings.courseSettings.quiz,
                                        showReportAndCorrectAnswers: v,
                                    },
                                })
                            }
                        />
                    </div>
                    <p className="pt-2 text-xs font-semibold text-neutral-600">
                        {t('courseSettings.assignmentHeading')}
                    </p>
                    {(['hideAttemptsAllowed', 'hideRepeatedTitle'] as const).map((key) => (
                        <div key={key} className="flex items-center justify-between gap-4">
                            <Label className="text-xs">{t(`courseSettings.${key}`)}</Label>
                            <Switch aria-label={t(`courseSettings.${key}`)}
                                checked={settings.courseSettings.assignment[key]}
                                onCheckedChange={(v) =>
                                    update('courseSettings', {
                                        ...settings.courseSettings,
                                        assignment: {
                                            ...settings.courseSettings.assignment,
                                            [key]: v,
                                        },
                                    })
                                }
                            />
                        </div>
                    ))}
                </SectionCard>
            </section>

            <section id="grp-notifications" className="space-y-6">
            <SectionJumpChips sectionId="grp-notifications" onJump={jumpToCard} />
            <SectionCard
                id="sd-notifications"
                title={t('notifications.cardTitle')}
                description={t('notifications.cardDescription')}
                className="scroll-mt-24"
                bodyClassName="space-y-2"
            >
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('notifications.allowSystemAlerts')}</Label>
                        <Switch aria-label={t('notifications.allowSystemAlerts')}
                            checked={settings.notifications.allowSystemAlerts}
                            onCheckedChange={(v) =>
                                update('notifications', {
                                    ...settings.notifications,
                                    allowSystemAlerts: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('notifications.allowDashboardPins')}</Label>
                        <Switch aria-label={t('notifications.allowDashboardPins')}
                            checked={settings.notifications.allowDashboardPins}
                            onCheckedChange={(v) =>
                                update('notifications', {
                                    ...settings.notifications,
                                    allowDashboardPins: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <Label className="text-xs">{t('notifications.allowBatchStream')}</Label>
                        <Switch aria-label={t('notifications.allowBatchStream')}
                            checked={settings.notifications.allowBatchStream}
                            onCheckedChange={(v) =>
                                update('notifications', {
                                    ...settings.notifications,
                                    allowBatchStream: v,
                                })
                            }
                        />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                        <div>
                            <Label className="text-xs">{t('notifications.allowAppOverlays')}</Label>
                            <p className="text-xs text-muted-foreground">
                                {t('notifications.appOverlaysHint')}
                            </p>
                        </div>
                        <Switch aria-label={t('notifications.allowAppOverlays')}
                            checked={settings.notifications.allowAppOverlays}
                            onCheckedChange={(v) =>
                                update('notifications', {
                                    ...settings.notifications,
                                    allowAppOverlays: v,
                                })
                            }
                        />
                    </div>
                </SectionCard>

            <SectionCard
                id="sd-post-login"
                title={t('postLoginRedirect.cardTitle')}
                description={t('postLoginRedirect.cardDescription')}
                className="scroll-mt-24"
            >
                    <Input
                        className="h-8 w-80"
                        value={settings.postLoginRedirectRoute}
                        onChange={(e) => update('postLoginRedirectRoute', e.target.value)}
                    />
                </SectionCard>
            </section>
            <section id="grp-theme" className="space-y-6">
            <SectionJumpChips sectionId="grp-theme" onJump={jumpToCard} />
                {/* The same editor as Settings → Appearance (one THEME_SETTING
                    blob, its own Save button); here it also feeds the live
                    preview. */}
                <Card id="sd-theme" className="scroll-mt-24 transition-shadow">
                    <div className="space-y-3 p-4">
                        {/* The theme is its own setting with its own Save button;
                            the page's unsaved-changes bar covers only the rest. */}
                        <p className="border border-neutral-200 rounded-md bg-neutral-50 px-3 py-2 text-xs text-neutral-700">
                            {t('themeSection.separateSave')}
                        </p>
                        <ThemeSectionBoundary
                            fallback={<div className="text-sm text-danger-600">{t('loadError')}</div>}
                        >
                            <Suspense fallback={<div className="text-sm">{t('loading')}</div>}>
                                <ThemeEditor
                                    onDraftChange={setThemeDraft}
                                    onLegacySkinWritten={keepUiTypeInStep}
                                />
                            </Suspense>
                        </ThemeSectionBoundary>
                    </div>
                </Card>
                <div id="sd-app-layout" className="scroll-mt-24 transition-shadow">
                    <StudentLayoutCard
                        value={settings.layout}
                        onChange={(layout) => update('layout', layout)}
                        sidebarTabs={settings.sidebar.tabs}
                    />
                </div>
            </section>
            </SettingsSectionsLayout>
            </div>
            {previewOpen && (
                <PreviewDock>
                    <StudentLivePreview
                        settings={settings}
                        themeDraft={themeDraft}
                        onClose={() => setPreviewOpen(false)}
                    />
                </PreviewDock>
            )}
            </div>

            <UnsavedChangesBar
                dirty={hasChanges}
                saving={saving}
                onSave={onSave}
                onDiscard={discardChanges}
            />
        </SettingsPageShell>
    );
}

// ── Settings finder ─────────────────────────────────────────────────────────
// Every card on this page, the tab it lives on, and extra words admins search
// for. Titles and descriptions come from the card's own strings, so the
// finder matches what the admin reads on screen, in their language.
interface SettingsCardEntry {
    id: string;
    section: string;
    /** i18n prefix holding cardTitle / cardDescription. */
    key: string;
    keywords: string;
}
const SETTINGS_CARD_INDEX: SettingsCardEntry[] = [
    {
        id: 'sd-theme',
        section: 'grp-theme',
        key: 'themeSection',
        keywords: 'theme brand colour color font skin play corners density gradient appearance',
    },
    {
        id: 'sd-app-layout',
        section: 'grp-theme',
        key: 'layoutBuilder',
        keywords:
            'footer bottom bar tab header back home button page title logo rail navigation wallpaper background live class center button floating mobile tablet windows app',
    },
    {
        id: 'sd-sidebar',
        section: 'grp-layout',
        key: 'sidebar',
        keywords: 'menu tabs sub tabs navigation custom tab app download links',
    },
    { id: 'sd-ui', section: 'grp-layout', key: 'ui', keywords: 'skin theme ui type' },
    {
        id: 'sd-widgets',
        section: 'grp-layout',
        key: 'widgets',
        keywords: 'dashboard home cards widgets order hide get app',
    },
    {
        id: 'sd-course-details',
        section: 'grp-learning',
        key: 'courseDetails',
        keywords:
            'course page outline content structure teachers slides feedback doubt mark complete learning path enrolled read aloud listen voice audio text to speech tts',
    },
    {
        id: 'sd-all-courses',
        section: 'grp-learning',
        key: 'allCourses',
        keywords: 'courses page tabs in progress completed custom tabs instructor',
    },
    {
        id: 'sd-live-classes',
        section: 'grp-learning',
        key: 'liveClasses',
        keywords: 'live class recordings attendance past sessions materials',
    },
    {
        id: 'sd-tutorials',
        section: 'grp-learning',
        key: 'tutorials',
        keywords: 'tour guide help pdf onboarding walkthrough',
    },
    {
        id: 'sd-concentration',
        section: 'grp-learning',
        key: 'concentration',
        keywords: 'focus check attention video prompt',
    },
    {
        id: 'sd-course-settings',
        section: 'grp-learning',
        key: 'courseSettings',
        keywords: 'quiz correct answers celebrate report',
    },
    {
        id: 'sd-permissions',
        section: 'grp-profile',
        key: 'permissions',
        keywords: 'edit profile delete account files reports access',
    },
    {
        id: 'sd-profile',
        section: 'grp-profile',
        key: 'profilePage',
        keywords: 'profile membership guardian badges academic contact language terms',
    },
    {
        id: 'sd-fees',
        section: 'grp-profile',
        key: 'fees',
        keywords: 'fee fees dues payment installments receipts pay plan',
    },
    {
        id: 'sd-login',
        section: 'grp-account',
        key: 'loginSignup',
        keywords: 'login signup register google github otp email password username',
    },
    {
        id: 'sd-sessions',
        section: 'grp-account',
        key: 'sessions',
        keywords: 'devices active concurrent sessions logins limit',
    },
    {
        id: 'sd-notifications',
        section: 'grp-notifications',
        key: 'notifications',
        keywords: 'alerts pins overlay announcements stream push',
    },
    {
        id: 'sd-post-login',
        section: 'grp-notifications',
        key: 'postLoginRedirect',
        keywords: 'after login redirect landing page route',
    },
];

const learnerPluralTerm = () => getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner);

/** Card title as shown on screen (a few cards keep theirs outside this page). */
function cardTitle(entry: SettingsCardEntry, t: TFunction): string {
    if (entry.key === 'themeSection') return t('finder.themeTitle');
    if (entry.key === 'sessions') return t('finder.sessionsTitle');
    return t(`${entry.key}.cardTitle`, { learnerPlural: learnerPluralTerm() });
}
function cardDescription(entry: SettingsCardEntry, t: TFunction): string {
    if (entry.key === 'themeSection' || entry.key === 'sessions') return '';
    return t(`${entry.key}.cardDescription`, {
        learnerPlural: learnerPluralTerm(),
        defaultValue: '',
    });
}

function SettingsFinder({
    sections,
    onJump,
}: {
    sections: SettingsSectionGroup[];
    onJump: (cardId: string) => void;
}): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    const [query, setQuery] = useState('');
    const [open, setOpen] = useState(false);
    const sectionLabel = (id: string) =>
        sections.flatMap((g) => g.sections).find((s) => s.id === id)?.label ?? '';

    const words = query.toLowerCase().split(/\s+/).filter(Boolean);
    const results = words.length
        ? SETTINGS_CARD_INDEX.filter((entry) => {
              const haystack = [
                  cardTitle(entry, t),
                  cardDescription(entry, t),
                  sectionLabel(entry.section),
                  entry.keywords,
              ]
                  .join(' ')
                  .toLowerCase();
              return words.every((w) => haystack.includes(w));
          }).slice(0, 8)
        : [];

    const pick = (id: string) => {
        onJump(id);
        setOpen(false);
        setQuery('');
    };

    return (
        <div className="relative mb-4 max-w-xl">
            
            <SearchField
                fill
                placeholder={t('finder.placeholder')}
                value={query}
                onChange={(e) => {
                    setQuery(e.target.value);
                    setOpen(true);
                }}
                onFocus={() => setOpen(true)}
                onBlur={() => window.setTimeout(() => setOpen(false), 150)}
                onKeyDown={(e) => {
                    if (e.key === 'Enter' && results[0]) pick(results[0].id);
                    if (e.key === 'Escape') {
                        setQuery('');
                        setOpen(false);
                    }
                }}
                aria-label={t('finder.placeholder')}
                onClear={() => setQuery('')}
                clearLabel={t('finder.clear')}
            />
            
            {open && words.length > 0 && (
                <div className="absolute inset-x-0 top-full z-30 mt-1 overflow-hidden rounded-md border border-neutral-200 bg-white shadow-lg">
                    {results.length === 0 ? (
                        <p className="px-3 py-2 text-sm text-neutral-500">{t('finder.noResults')}</p>
                    ) : (
                        results.map((entry) => (
                            <button
                                key={entry.id}
                                type="button"
                                className="flex w-full flex-col items-start gap-0.5 px-3 py-2 text-start hover:bg-primary-50"
                                onMouseDown={(e) => e.preventDefault()}
                                onClick={() => pick(entry.id)}
                            >
                                <span className="text-sm font-medium text-neutral-800">
                                    {cardTitle(entry, t)}
                                </span>
                                <span className="text-xs text-neutral-500">
                                    {sectionLabel(entry.section)}
                                    {cardDescription(entry, t)
                                        ? ` · ${cardDescription(entry, t)}`
                                        : ''}
                                </span>
                            </button>
                        ))
                    )}
                </div>
            )}
        </div>
    );
}

/** "On this tab" chips: one per card, jumps to it. Hidden for one-card tabs. */
function SectionJumpChips({
    sectionId,
    onJump,
}: {
    sectionId: string;
    onJump: (cardId: string) => void;
}): JSX.Element | null {
    const { t } = useTranslation('settingsStudentDisplay');
    const entries = SETTINGS_CARD_INDEX.filter((c) => c.section === sectionId);
    if (entries.length < 2) return null;
    return (
        <div className="flex flex-wrap items-center gap-2">
            <span className="text-xs font-medium text-neutral-500">{t('finder.onThisTab')}</span>
            {entries.map((entry) => (
                <button
                    key={entry.id}
                    type="button"
                    onClick={() => onJump(entry.id)}
                    className="rounded-full border border-neutral-200 bg-white px-3 py-1 text-xs text-neutral-700 transition-colors hover:border-primary-300 hover:bg-primary-50"
                >
                    {cardTitle(entry, t)}
                </button>
            ))}
        </div>
    );
}

// ── Theme section error boundary ────────────────────────────────────────────
// ThemeEditor reads the institute with a suspense query. If that read fails it
// must only blank this card, never the rest of Student Display, which did not
// depend on it before the theme section moved in here.
class ThemeSectionBoundary extends React.Component<
    { fallback: React.ReactNode; children: React.ReactNode },
    { hasError: boolean }
> {
    state = { hasError: false };
    static getDerivedStateFromError() {
        return { hasError: true };
    }
    componentDidCatch(error: unknown) {
        console.error('Theme section failed to load', error);
    }
    render() {
        return this.state.hasError ? this.props.fallback : this.props.children;
    }
}

// ── Live preview dock ───────────────────────────────────────────────────────
// Keeps the preview in view while the settings column scrolls. CSS sticky
// cannot do it here: an ancestor in the app layout is overflow-x-hidden, which
// makes it the sticky container without ever scrolling. So on xl the aside
// reserves the column and the panel is fixed at that column's position.
function PreviewDock({ children }: { children: React.ReactNode }): JSX.Element {
    const ref = useRef<HTMLElement>(null);
    const [box, setBox] = useState<{ left: number; width: number } | null>(null);
    useLayoutEffect(() => {
        const el = ref.current;
        if (!el) return;
        const measure = () => {
            const r = el.getBoundingClientRect();
            setBox(window.innerWidth >= 1280 ? { left: r.left, width: r.width } : null);
        };
        measure();
        const ro = new ResizeObserver(measure);
        ro.observe(el);
        window.addEventListener('resize', measure);
        return () => {
            ro.disconnect();
            window.removeEventListener('resize', measure);
        };
    }, []);
    return (
        <aside ref={ref} className="mt-6 shrink-0 xl:mt-0 xl:w-2/5">
            <div
                className={cn(box && 'fixed bottom-4 top-16 z-10 overflow-y-auto')}
                style={box ? { left: box.left, width: box.width } : undefined} // design-lint-ignore: docks the panel at its measured column
            >
                {children}
            </div>
        </aside>
    );
}

// ── Enrolled course-details layout picker ───────────────────────────────────
// What a learner sees on their own course page (the /study-library one they
// land on after enrolling). The catalogue and the shopper-facing course page
// are separate screens this never touches, so a buyer still gets the
// description and price they need to decide.
function EnrolledLayoutPicker({
    value,
    onChange,
}: {
    value: EnrolledCourseLayout;
    onChange: (v: EnrolledCourseLayout) => void;
}): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    return (
        <div className="pb-4 border-b">
            <div className="text-sm font-semibold">{t('enrolledLayout.title')}</div>
            <p className="text-xs text-muted-foreground max-w-prose">
                {t('enrolledLayout.hint')}
            </p>
            <div className="mt-3 grid grid-cols-1 md:grid-cols-2 gap-3">
                <NavOptionCard
                    selected={value === 'full'}
                    onSelect={() => onChange('full')}
                    title={t('enrolledLayout.fullTitle')}
                    badge={t('enrolledLayout.fullBadge')}
                    description={<>{t('enrolledLayout.fullDescription')}</>}
                    preview={<FullLayoutPreview />}
                />
                <NavOptionCard
                    selected={value === 'contentOnly'}
                    onSelect={() => onChange('contentOnly')}
                    title={t('enrolledLayout.contentOnlyTitle')}
                    badge={t('enrolledLayout.contentOnlyBadge')}
                    description={
                        <Trans i18nKey="settingsStudentDisplay:enrolledLayout.contentOnlyDescription">
                            Just the title and the <strong>Content Structure</strong> card. No
                            description, tags, banner, highlights or right-hand card. Opening
                            the card drills <strong>Subject → Module → Chapter</strong> as
                            large cards, then the slides open in the viewer. The tab, outline
                            and overview settings below stop applying to enrolled learners.
                        </Trans>
                    }
                    preview={<ContentOnlyLayoutPreview />}
                />
            </div>
        </div>
    );
}

// Mock of today's page: two columns, marketing copy left, stats card right.
function FullLayoutPreview(): JSX.Element {
    return (
        <div className="rounded-md border border-neutral-200 bg-neutral-50 overflow-hidden p-2">
            <div className="grid grid-cols-3 gap-2">
                <div className="col-span-2 space-y-1">
                    <div className="flex gap-1">
                        <span className="h-2 w-6 rounded-full bg-primary-200" />
                        <span className="h-2 w-8 rounded-full bg-primary-200" />
                    </div>
                    <div className="h-2.5 w-4/5 rounded bg-neutral-300" />
                    <div className="h-1.5 w-full rounded bg-neutral-200" />
                    <div className="h-1.5 w-3/4 rounded bg-neutral-200" />
                    <div className="mt-2 h-10 rounded border border-neutral-200 bg-white" />
                </div>
                <div className="space-y-1 rounded border border-neutral-200 bg-white p-1.5">
                    <div className="h-1.5 w-full rounded bg-neutral-200" />
                    <div className="h-1.5 w-2/3 rounded bg-neutral-200" />
                    <div className="h-1.5 w-3/4 rounded bg-neutral-200" />
                    <div className="h-1.5 w-1/2 rounded bg-neutral-200" />
                </div>
            </div>
        </div>
    );
}

// Mock of the focused page: title + a single card of large content tiles.
function ContentOnlyLayoutPreview(): JSX.Element {
    return (
        <div className="rounded-md border border-neutral-200 bg-neutral-50 overflow-hidden p-2">
            <div className="h-2.5 w-1/2 rounded bg-neutral-300" />
            <div className="mt-2 rounded border border-neutral-200 bg-white p-1.5">
                <div className="mb-1.5 h-1.5 w-1/3 rounded bg-neutral-300" />
                <div className="grid grid-cols-3 gap-1.5">
                    {[0, 1, 2].map((i) => (
                        <div
                            key={i}
                            className="space-y-1 rounded border border-neutral-200 p-1"
                        >
                            <div className="h-6 rounded bg-neutral-100" />
                            <div className="h-1.5 w-4/5 rounded bg-neutral-200" />
                        </div>
                    ))}
                </div>
            </div>
        </div>
    );
}

// ── Sidebar content navigation picker ───────────────────────────────────────
// Two mutually-exclusive modes for the slide viewer sidebar. Rendered as a
// pair of radio-style cards, each containing a tiny live mock of how the
// learner's sidebar will look. The mocks are pure markup (no data fetches)
// so the admin sees the outcome before saving.
function SidebarNavigationPicker({
    value,
    onChange,
}: {
    value: SlidesSidebarNavigation;
    onChange: (v: SlidesSidebarNavigation) => void;
}): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    return (
        <div className="mt-4 border-t pt-4">
            <div className="mb-1 flex items-baseline justify-between gap-2">
                <div>
                    <div className="text-sm font-semibold">{t('sidebarNav.title')}</div>
                    <p className="max-w-prose text-xs text-muted-foreground">
                        {t('sidebarNav.hint')}
                    </p>
                </div>
            </div>
            <div className="mt-3 grid grid-cols-1 gap-3 md:grid-cols-2 xl:grid-cols-4">
                <NavOptionCard
                    selected={value === 'breadcrumb'}
                    onSelect={() => onChange('breadcrumb')}
                    title={t('sidebarNav.breadcrumbTitle')}
                    badge={t('sidebarNav.breadcrumbBadge')}
                    description={
                        <Trans i18nKey="settingsStudentDisplay:sidebarNav.breadcrumbDescription">
                            Sidebar lists <strong>only the current chapter&apos;s slides</strong>.
                            To jump to another module or subject, the learner taps the breadcrumb
                            at the top and picks from a dropdown. Best when courses are small or
                            you want learners focused on the current chapter.
                        </Trans>
                    }
                    preview={<BreadcrumbModePreview />}
                />
                <NavOptionCard
                    selected={value === 'ancestors'}
                    onSelect={() => onChange('ancestors')}
                    title={t('sidebarNav.treeTitle')}
                    badge={t('sidebarNav.treeBadge')}
                    description={
                        <Trans i18nKey="settingsStudentDisplay:sidebarNav.treeDescription">
                            Sidebar shows the <strong>entire Subject → Module → Chapter → Slide tree</strong>.
                            Learners can scan, expand and jump to any slide without leaving the
                            viewer. The breadcrumb becomes a passive label. Best for longer
                            courses where side-by-side discovery matters.
                        </Trans>
                    }
                    preview={<TreeModePreview />}
                />
                <NavOptionCard
                    selected={value === 'lessons'}
                    onSelect={() => onChange('lessons')}
                    title={t('sidebarNav.lessonsTitle')}
                    badge={t('sidebarNav.lessonsBadge')}
                    description={
                        <Trans i18nKey="settingsStudentDisplay:sidebarNav.lessonsDescription">
                            The whole course as a <strong>flat list of lessons</strong>, each
                            with a thumbnail, a full two-line title and its length. Chapters
                            become headings rather than toggles, so nothing has to be expanded,
                            and a course-wide progress bar sits at the top. Best for courses
                            learners work through in order.
                        </Trans>
                    }
                    preview={<LessonListModePreview />}
                />
                <NavOptionCard
                    selected={value === 'hidden'}
                    onSelect={() => onChange('hidden')}
                    title={t('sidebarNav.hiddenTitle')}
                    badge={t('sidebarNav.hiddenBadge')}
                    description={
                        <Trans i18nKey="settingsStudentDisplay:sidebarNav.hiddenDescription">
                            The viewer shows <strong>only the slide</strong>. Learners move with
                            the <strong>Previous / Next</strong> buttons above the content, which
                            roll over into the next or previous chapter at the edges. Best when
                            you want a single, guided path with nothing to browse past.
                        </Trans>
                    }
                    preview={<NoSidebarModePreview />}
                />
            </div>
        </div>
    );
}
function NavOptionCard({
    selected,
    onSelect,
    title,
    badge,
    description,
    preview,
}: {
    selected: boolean;
    onSelect: () => void;
    title: string;
    badge?: string;
    description: React.ReactNode;
    preview: React.ReactNode;
}): JSX.Element {
    return (
        <button
            type="button"
            onClick={onSelect}
            aria-pressed={selected}
            className={`relative text-left rounded-lg border-2 p-3 transition-all focus:outline-none focus:ring-2 focus:ring-primary-300 ${
                selected
                    ? 'border-primary-300 bg-primary-50'
                    : 'border-neutral-200 bg-white hover:border-neutral-300'
            }`}
        >
            {selected && (
                <span className="absolute top-2 end-2 inline-flex h-5 w-5 items-center justify-center rounded-full bg-primary-500 text-primary-foreground shadow-sm">
                    <Check className="h-3 w-3" />
                </span>
            )}
            <div className="flex items-center gap-2">
                <div className="text-sm font-semibold">{title}</div>
                {badge && (
                    <span className="text-caption font-medium capitalize text-neutral-700 bg-neutral-100 rounded-full px-2 py-0.5">
                        {badge}
                    </span>
                )}
            </div>
            <p className="text-xs text-muted-foreground mt-1 leading-relaxed">
                {description}
            </p>
            <div className="mt-3">{preview}</div>
        </button>
    );
}

// Mock of the legacy view: breadcrumb with a dropdown arrow + a flat slide list.
function BreadcrumbModePreview(): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    return (
        <div className="rounded-md border border-neutral-200 bg-neutral-50 overflow-hidden">
            <div className="flex items-center gap-1 px-2 py-1.5 border-b border-neutral-200 text-2xs text-neutral-600 bg-white">
                <span className="flex items-center gap-0.5 rounded px-1 py-0.5 bg-neutral-100">
                    S1 <CaretDown className="h-2.5 w-2.5" />
                </span>
                <CaretRight className="h-2.5 w-2.5 text-neutral-400" />
                <span className="flex items-center gap-0.5 rounded px-1 py-0.5 bg-neutral-100">
                    M1 <CaretDown className="h-2.5 w-2.5" />
                </span>
                <CaretRight className="h-2.5 w-2.5 text-neutral-400" />
                <span className="font-semibold text-neutral-800">C1</span>
            </div>
            <div className="p-2 space-y-1">
                <MockSlideRow label={t('preview.introVideo')} active />
                <MockSlideRow label={t('preview.readingNote')} />
                <MockSlideRow label={t('preview.practiceQuiz')} />
            </div>
        </div>
    );
}

// Mock of the sidebar-less view: just the slide, with Prev/Next above it.
function NoSidebarModePreview(): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    return (
        <div className="rounded-md border border-neutral-200 bg-neutral-50 overflow-hidden">
            <div className="flex items-center gap-1 px-2 py-1.5 border-b border-neutral-200 bg-white">
                <span className="truncate text-2xs font-semibold text-neutral-800">
                    {t('preview.integerLine')}
                </span>
                <span className="ms-auto flex items-center gap-1">
                    <span className="flex items-center gap-0.5 rounded border border-neutral-200 px-1 py-0.5 text-2xs text-neutral-600">
                        <CaretLeft className="h-2 w-2" /> {t('preview.prev')}
                    </span>
                    <span className="text-2xs text-neutral-500">2 / 6</span>
                    <span className="flex items-center gap-0.5 rounded border border-neutral-200 px-1 py-0.5 text-2xs text-neutral-600">
                        {t('preview.next')} <CaretRight className="h-2 w-2" />
                    </span>
                </span>
            </div>
            <div className="space-y-1 p-2">
                <div className="h-8 rounded bg-neutral-200/70" />
                <div className="h-1.5 w-4/5 rounded bg-neutral-200" />
                <div className="h-1.5 w-3/5 rounded bg-neutral-200" />
            </div>
        </div>
    );
}

// Mock of the tree view: nested subjects/modules/chapters/slides with chevrons.
function TreeModePreview(): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    return (
        <div className="rounded-md border border-neutral-200 bg-neutral-50 overflow-hidden">
            <div className="px-2 py-1.5 border-b border-neutral-200 text-2xs text-neutral-500 bg-white font-medium">
                {t('preview.courseContent')}
            </div>
            <div className="py-1">
                <MockTreeRow indent={0} chevron="down" label={t('preview.algebra')} bold />
                <MockTreeRow indent={1} chevron="down" label={t('preview.numbers')} />
                <MockTreeRow indent={2} chevron="right" label={t('preview.basics')} />
                <MockTreeRow indent={2} chevron="down" label={t('preview.integers')} activeAncestor />
                <MockSlideRow label={t('preview.integerLine')} depth={3} />
                <MockSlideRow label={t('preview.practiceSet')} depth={3} active />
                <MockTreeRow indent={1} chevron="right" label={t('preview.fractions')} muted />
                <MockTreeRow indent={0} chevron="right" label={t('preview.geometry')} muted />
            </div>
        </div>
    );
}

// Mock of the lesson list: a progress line, chapter headings and thumbnail rows.
function LessonListModePreview(): JSX.Element {
    const { t } = useTranslation('settingsStudentDisplay');
    return (
        <div className="overflow-hidden rounded-md border border-neutral-200 bg-neutral-50">
            <div className="border-b border-neutral-200 bg-white px-2 py-1.5">
                <div className="text-2xs font-medium text-neutral-600">{t('preview.completedCount')}</div>
                <div className="mt-1 h-1 w-full overflow-hidden rounded-full bg-neutral-200">
                    <div className="h-full w-1/6 rounded-full bg-primary-400" />
                </div>
            </div>
            <div className="py-1">
                <div className="px-2 pb-0.5 pt-1.5 text-2xs font-semibold text-neutral-800">
                    {t('preview.basics')}
                </div>
                <MockLessonRow label={t('preview.welcomeToCourse')} meta={t('preview.minutesShort', { count: 9 })} tone="bg-info-50" done />
                <MockLessonRow label={t('preview.howNumbersBehave')} meta={t('preview.minutesShort', { count: 4 })} tone="bg-warning-100" />
                <div className="px-2 pb-0.5 pt-2 text-2xs font-semibold text-neutral-800">
                    {t('preview.integers')}
                </div>
                <MockLessonRow label={t('preview.theIntegerLine')} meta={t('preview.minutesShort', { count: 12 })} tone="bg-info-50" active />
                <MockLessonRow label={t('preview.practiceSet')} meta={t('preview.questionsCount', { count: 6 })} tone="bg-success-100" />
            </div>
        </div>
    );
}

function MockLessonRow({
    label,
    meta,
    tone,
    active,
    done,
}: {
    label: string;
    meta: string;
    tone: string;
    active?: boolean;
    done?: boolean;
}): JSX.Element {
    return (
        <div
            className={`flex items-center gap-1.5 border-s-2 px-2 py-1 ${
                active ? 'border-primary-300 bg-primary-50' : 'border-transparent'
            }`}
        >
            <span className={`h-4 w-6 shrink-0 rounded-sm ${done ? 'bg-success-200' : tone}`} />
            <span className="min-w-0 flex-1">
                <span
                    className={`block truncate text-2xs ${
                        active
                            ? 'font-semibold text-primary-700'
                            : done
                              ? 'text-neutral-500'
                              : 'text-neutral-700'
                    }`}
                >
                    {label}
                </span>
                <span className="block text-2xs text-neutral-500">{meta}</span>
            </span>
        </div>
    );
}
function MockSlideRow({
    label,
    active,
    depth = 0,
}: {
    label: string;
    active?: boolean;
    depth?: number;
}): JSX.Element {
    return (
        <div
            style={{ paddingLeft: `${depth * 10 + 8}px` }}
            className={`flex items-center gap-1.5 px-2 py-0.5 text-caption font-medium rounded-full ${
                active
                    ? 'bg-primary-50 text-primary-700 font-medium'
                    : 'text-neutral-700'
            }`}
        >
            <span
                className={`h-1.5 w-1.5 rounded-full ${
                    active ? 'bg-primary-500' : 'bg-neutral-300'
                }`}
            />
            <span className="truncate">{label}</span>
        </div>
    );
}

function MockTreeRow({
    indent,
    chevron,
    label,
    bold,
    muted,
    activeAncestor,
}: {
    indent: number;
    chevron: 'down' | 'right';
    label: string;
    bold?: boolean;
    muted?: boolean;
    activeAncestor?: boolean;
}): JSX.Element {
    const Icon = chevron === 'down' ? CaretDown : CaretRight;
    return (
        <div
            style={{ paddingLeft: `${indent * 10 + 4}px` }}
            className={`flex items-center gap-1 px-2 py-1 text-2xs ${
                muted
                    ? 'text-neutral-500'
                    : activeAncestor
                    ? 'text-primary-700 bg-primary-50 font-semibold'
                    : bold
                    ? 'text-neutral-800 font-semibold'
                    : 'text-neutral-700'
            }`}
        >
            <Icon className="h-2.5 w-2.5 flex-shrink-0" />
            <span className="truncate">{label}</span>
        </div>
    );
}
