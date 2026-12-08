/**
 * SidebarSearch — the global search palette.
 *
 * One place to find anything: pages and sub-pages (with everyday words, e.g.
 * "fees", "exam" — search-keywords.ts), settings screens, and records looked up
 * as you type (learners, leads, courses, staff — global-search-records.ts). A
 * question goes to the admin assistant. Only what the role can open is offered.
 * Opens from the top bar box, the rail icon, ⌘K / Ctrl K or "/" (global-search-store.ts).
 */

import React, { useEffect, useCallback, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
    CommandDialog,
    CommandInput,
    CommandList,
    CommandEmpty,
    CommandGroup,
    CommandItem,
    CommandSeparator,
} from '@/components/ui/command';
import { useNavigate } from '@tanstack/react-router';
import { cn } from '@/lib/utils';
import { getCategoryColors } from './sidebar-colors';
import { groupSearchWords, RAIL_GROUPS, resolveGroup } from '@/lib/capabilities/rail-groups';
import { useRailGroupLabel } from '@/hooks/useRailGroupLabel';
import { SidebarItemsType, SidebarCategory } from '@/types/layout-container/layout-container-types';
import type { DisplaySettingsData } from '@/types/display-settings';
import {
    LockKey,
    GearSix,
    Student,
    AddressBook,
    BookOpen,
    UserCircle,
    Sparkle,
    ClockCounterClockwise,
    CircleNotch,
} from '@phosphor-icons/react';
import { useGlobalSearch, isTypingTarget } from './global-search-store';
import {
    MIN_RECORD_QUERY,
    logSearch,
    recordAccessFromRoutes,
    type SearchPick,
    useRecordSearch,
    type RecordHit,
} from './global-search-records';
import { looksLikeQuestion, tabSearchWords } from '@/lib/capabilities/search-keywords';
import { useAssistDock } from '@/components/assist-dock/store';
import { getRecentTabs } from './recent-tabs-store';
import { recordRecentTab } from './recent-tabs-store';
import { parseSidebarLink } from './helper';
import { SETTINGS_TAB_ICONS } from './sidebar-panel';
import {
    getAvailableSettingsTabs,
    SETTINGS_DOMAIN_ORDER,
    type SettingsTabEntry,
} from '@/routes/settings/-utils/utils';
import {
    collectNavEntries,
    filterRecentEntries,
    filterSearchableItems,
} from '@/lib/capabilities/nav-access';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { filterSettingsTabs } from '@/routes/settings/-utils/settings-entitlements';

interface SidebarSearchProps {
    /** Already role + display-settings filtered items */
    sidebarItems: SidebarItemsType[];
    instituteId?: string;
    /** Sidebar category visibility — hidden categories are dropped from results. */
    sidebarCategories?: DisplaySettingsData['sidebarCategories'];
}

export const SidebarSearch: React.FC<SidebarSearchProps> = ({
    sidebarItems,
    instituteId,
    sidebarCategories,
}) => {
    const navigate = useNavigate();
    const { t } = useTranslation('sidebarSearch');
    const open = useGlobalSearch((s) => s.open);
    const onOpenChange = useGlobalSearch((s) => s.setOpen);
    const toggle = useGlobalSearch((s) => s.toggle);
    const setMounted = useGlobalSearch((s) => s.setMounted);
    const askAssistant = useAssistDock((s) => s.askAssistant);

    // The top bar shows its search box only while a palette is mounted.
    useEffect(() => {
        setMounted(true);
        return () => setMounted(false);
    }, [setMounted]);

    // ⌘K / Ctrl K anywhere; "/" when not typing in a field.
    useEffect(() => {
        const down = (e: KeyboardEvent) => {
            if (e.key === 'k' && (e.metaKey || e.ctrlKey)) {
                e.preventDefault();
                toggle();
            } else if (
                e.key === '/' &&
                !e.metaKey &&
                !e.ctrlKey &&
                !e.altKey &&
                !isTypingTarget(e.target)
            ) {
                e.preventDefault();
                onOpenChange(true);
            }
        };
        document.addEventListener('keydown', down);
        return () => document.removeEventListener('keydown', down);
    }, [toggle, onOpenChange]);

    // What is typed, and the same text after a short pause (for record lookups).
    const [query, setQuery] = useState('');
    const [debounced, setDebounced] = useState('');
    useEffect(() => {
        const id = setTimeout(() => setDebounced(query), 250);
        return () => clearTimeout(id);
    }, [query]);
    // What the person picked this time (null = closed without picking).
    const pickRef = useRef<{ type: SearchPick; label?: string } | null>(null);
    const pick = (type: SearchPick, label?: string) => {
        pickRef.current = { type, label };
    };
    const latest = useRef({ query: '', pageHits: 0, recordHits: 0 });
    useEffect(() => {
        if (!open) {
            // One log row per search, sent when the palette closes.
            const { query: q, pageHits, recordHits } = latest.current;
            if (q.trim()) {
                logSearch({
                    query: q,
                    pickedType: pickRef.current?.type ?? 'none',
                    pickedLabel: pickRef.current?.label,
                    pageHits,
                    recordHits,
                });
            }
            pickRef.current = null;
            latest.current = { query: '', pageHits: 0, recordHits: 0 };
            setQuery('');
            setDebounced('');
        }
    }, [open]);

    // Records are looked up only for list pages the role can open.
    const openRoutes = React.useMemo(
        () =>
            collectNavEntries(sidebarItems, { instituteId, sidebarCategories })
                .filter((e) => !e.locked)
                .map((e) => e.path),
        [sidebarItems, instituteId, sidebarCategories]
    );
    const access = React.useMemo(() => recordAccessFromRoutes(openRoutes), [openRoutes]);
    const records = useRecordSearch(debounced, access, open);
    const trimmed = query.trim();
    const isQuestion = looksLikeQuestion(trimmed);

    // Group items by category. Only what the user can open is offered: settings
    // (own rail icon), other institutes' items, hidden categories and anything
    // LOCKED are dropped — a locked entry here used to navigate straight past
    // its lock.
    const groupedItems = React.useMemo(() => {
        // Rail order. A tab two teams share is listed once, under its home group.
        const groups = Object.fromEntries(RAIL_GROUPS.map((g) => [g, []])) as unknown as Record<
            SidebarCategory,
            SidebarItemsType[]
        >;

        filterSearchableItems(sidebarItems, { instituteId, sidebarCategories }).forEach((item) => {
            groups[resolveGroup(item.category)]?.push(item);
        });

        return groups;
    }, [sidebarItems, instituteId, sidebarCategories]);

    // Every settings screen, grouped by its top-level domain — indexed
    // directly from the same registry the /settings page itself renders from,
    // so search can never drift out of sync with what's actually there.
    // MANAGED: only the plan's screens (settings-entitlements.ts).
    const entitlement = useEntitlement();
    const settingsByDomain = React.useMemo(() => {
        const map = new Map<string, SettingsTabEntry[]>();
        filterSettingsTabs(getAvailableSettingsTabs(), entitlement).forEach((entry) => {
            if (!map.has(entry.domain)) map.set(entry.domain, []);
            map.get(entry.domain)!.push(entry);
        });
        return map;
    }, [entitlement]);

    const handleSelect = useCallback(
        (to: string | undefined, title: string, category?: string, itemId?: string) => {
            if (!to) return;
            if (!pickRef.current) pickRef.current = { type: 'page', label: title };
            // Record in recent tabs
            recordRecentTab({
                id: itemId || to,
                label: title,
                route: to,
                category: resolveGroup(category),
            });
            // Sidebar links may carry a query ("/settings?selectedTab=…"); the
            // router only honours it when it's passed as `search`.
            const { to: path, search } = parseSidebarLink(to);
            navigate({ to: path, search });
            onOpenChange(false);
        },
        [navigate, onOpenChange]
    );

    // Settings entries navigate with a selectedTab search param, which the
    // generic handleSelect above doesn't support (no other caller needs it) —
    // kept as its own small handler instead of growing handleSelect's signature.
    const handleSettingsSelect = useCallback(
        (entry: SettingsTabEntry) => {
            pickRef.current = { type: 'setting', label: entry.value };
            recordRecentTab({
                id: entry.tab,
                label: entry.value,
                route: '/settings',
                category: 'CRM',
            });
            navigate({ to: '/settings', search: { selectedTab: entry.tab } });
            onOpenChange(false);
        },
        [navigate, onOpenChange]
    );

    // Same names the rail shows.
    const groupLabel = useRailGroupLabel();
    const categoryLabels: Record<string, string> = Object.fromEntries(
        RAIL_GROUPS.map((g) => [g, groupLabel(g)])
    );

    const renderItem = (item: SidebarItemsType) => {
        const colors = getCategoryColors(item.category);
        const Icon = item.icon;
        const results: React.ReactNode[] = [];

        // Main item
        if (item.to) {
            results.push(
                <CommandItem
                    key={item.id}
                    value={`${item.title} ${groupSearchWords(item, categoryLabels)}`}
                    keywords={[tabSearchWords(item.id)]}
                    onSelect={() => handleSelect(item.to, item.title, item.category, item.id)}
                    className="gap-3 px-3 py-2.5"
                >
                    {item.locked ? (
                        <LockKey size={18} weight="duotone" className="text-neutral-400" />
                    ) : (
                        <Icon size={18} weight="regular" className={cn(colors.text, 'shrink-0')} />
                    )}
                    <span className="flex-1 truncate">{item.title}</span>
                    {item.locked && (
                        <span className="text-2xs font-medium text-neutral-400">{t('locked')}</span>
                    )}
                </CommandItem>
            );
        }

        // Sub-items
        if (item.subItems) {
            item.subItems.forEach((sub) => {
                if (!sub.subItem || !sub.subItemLink) return;
                results.push(
                    <CommandItem
                        key={sub.subItemId}
                        value={`${sub.subItem} ${item.title} ${groupSearchWords(item, categoryLabels)}`}
                        keywords={[tabSearchWords(sub.subItemId)]}
                        onSelect={() =>
                            handleSelect(
                                sub.subItemLink,
                                sub.subItem || '',
                                item.category,
                                sub.subItemId
                            )
                        }
                        className="gap-3 px-3 py-2"
                    >
                        {/* Indent for sub-items — w-4 matches the 16px sibling icons */}
                        <div className="w-4 shrink-0" />
                        {sub.locked ? (
                            <LockKey size={16} weight="duotone" className="text-neutral-400" />
                        ) : (
                            <div
                                className={cn(
                                    'h-1.5 w-1.5 shrink-0 rounded-full',
                                    colors.text.replace('text-', 'bg-')
                                )}
                            />
                        )}
                        <span className="flex-1 truncate text-neutral-600">{sub.subItem}</span>
                        <span className="text-2xs text-neutral-400">{item.title}</span>
                    </CommandItem>
                );
            });
        }

        return results;
    };

    // Rough counts for the log: pages/settings whose name or words contain the query.
    const needle = trimmed.toLowerCase();
    const pageHits = needle
        ? Object.values(groupedItems)
              .flat()
              .filter((i) =>
                  `${i.title} ${tabSearchWords(i.id)} ${(i.subItems ?? []).map((s) => s.subItem).join(' ')}`
                      .toLowerCase()
                      .includes(needle)
              ).length +
          [...settingsByDomain.values()]
              .flat()
              .filter((e) =>
                  `${e.value} ${(e.keywords ?? []).join(' ')}`.toLowerCase().includes(needle)
              ).length
        : 0;
    const recordHits =
        records.learners.length +
        records.leads.length +
        records.courses.length +
        records.staff.length;
    latest.current = { query, pageHits, recordHits };

    const go = (to: string, search?: Record<string, string>) => {
        navigate({ to, search } as never);
        onOpenChange(false);
    };

    // Each record opens its list page already searched for that person or course.
    const recordGroups: {
        key: string;
        heading: string;
        icon: typeof Student;
        hits: RecordHit[];
        open: (hit: RecordHit) => void;
    }[] = [
        {
            key: 'learners',
            heading: t('groups.learners'),
            icon: Student,
            hits: records.learners,
            open: (hit) => {
                pick('learner', hit.title);
                go('/manage-students/students-list/', { name: hit.lookup || hit.title });
            },
        },
        {
            key: 'leads',
            heading: t('groups.leads'),
            icon: AddressBook,
            hits: records.leads,
            open: (hit) => {
                pick('lead', hit.title);
                go('/audience-manager/recent-leads/', {
                    search: hit.lookup || hit.title,
                    range: 'ALL',
                });
            },
        },
        {
            key: 'courses',
            heading: t('groups.courses'),
            icon: BookOpen,
            hits: records.courses,
            open: (hit) => {
                pick('course', hit.title);
                go('/study-library/courses/course-details', { courseId: hit.id });
            },
        },
        {
            key: 'staff',
            heading: t('groups.staff'),
            icon: UserCircle,
            hits: records.staff,
            open: (hit) => {
                pick('staff', hit.title);
                go('/manage-institute/teams/');
            },
        },
    ];

    const ask = () => {
        if (!trimmed) return;
        pick('assistant');
        onOpenChange(false);
        askAssistant(trimmed);
    };

    // Always offered once something is typed; first when it reads like a question.
    const askGroup = trimmed ? (
        <CommandGroup forceMount heading={t('groups.assistant')}>
            <CommandItem
                forceMount
                value={`__ask__ ${trimmed}`}
                onSelect={ask}
                className="gap-3 px-3 py-2.5"
            >
                <Sparkle size={18} weight="duotone" className="shrink-0 text-primary-500" />
                <span className="flex-1 truncate">{t('askAssistant', { query: trimmed })}</span>
                <span className="text-2xs text-neutral-400">{t('askHint')}</span>
            </CommandItem>
        </CommandGroup>
    ) : null;

    const recentEntries = !trimmed
        ? filterRecentEntries(getRecentTabs(), sidebarItems, {
              instituteId,
              sidebarCategories,
              canOpenSettings: sidebarItems.some((item) => item.id === 'settings'),
          }).slice(0, 5)
        : [];

    return (
        <CommandDialog
            open={open}
            onOpenChange={onOpenChange}
            // Wide, and near the top like a search page rather than a small dialog.
            contentClassName="top-[12vh] w-[760px] max-w-[94vw] translate-y-0 data-[state=closed]:slide-out-to-top-[10vh] data-[state=open]:slide-in-from-top-[10vh]" // design-lint-ignore: palette width/offset, no size token
        >
            <CommandInput
                placeholder={t('searchPlaceholder')}
                value={query}
                onValueChange={setQuery}
            />
            <CommandList
                className="max-h-[70vh]" // design-lint-ignore: viewport-relative palette height
            >
                <CommandEmpty>
                    {/* Only shows when nothing matched and no assistant row (empty box). */}
                    <div className="flex flex-col items-center gap-1 py-4">
                        <span className="text-sm text-neutral-500">{t('noResultsFound')}</span>
                        <span className="text-xs text-neutral-400">
                            {t('tryDifferentSearchTerm')}
                        </span>
                    </div>
                </CommandEmpty>

                {/* Empty box: where you were recently */}
                {recentEntries.length > 0 && (
                    <CommandGroup heading={t('groups.recent')}>
                        {recentEntries.map((entry) => (
                            <CommandItem
                                key={`recent-${entry.id}`}
                                value={`recent ${entry.label} ${entry.parentLabel ?? ''}`}
                                onSelect={() => {
                                    pick('recent', entry.label);
                                    handleSelect(
                                        entry.route,
                                        entry.label,
                                        entry.category,
                                        entry.id
                                    );
                                }}
                                className="gap-3 px-3 py-2.5"
                            >
                                <ClockCounterClockwise
                                    size={18}
                                    className="shrink-0 text-neutral-400"
                                />
                                <span className="flex-1 truncate">{entry.label}</span>
                                {entry.parentLabel && (
                                    <span className="text-2xs text-neutral-400">
                                        {entry.parentLabel}
                                    </span>
                                )}
                            </CommandItem>
                        ))}
                    </CommandGroup>
                )}

                {isQuestion && askGroup}

                {/* People and courses, looked up as you type */}
                {trimmed.length >= MIN_RECORD_QUERY && records.loading && (
                    <div className="flex items-center gap-2 px-4 py-2 text-xs text-neutral-400">
                        <CircleNotch size={14} className="animate-spin" />
                        {t('searchingRecords')}
                    </div>
                )}
                {recordGroups.map((group) =>
                    group.hits.length === 0 ? null : (
                        <CommandGroup key={group.key} forceMount heading={group.heading}>
                            {group.hits.map((hit) => {
                                const Icon = group.icon;
                                return (
                                    <CommandItem
                                        key={`${group.key}-${hit.id}`}
                                        forceMount
                                        value={`__${group.key}__ ${hit.id} ${hit.title}`}
                                        onSelect={() => group.open(hit)}
                                        className="gap-3 px-3 py-2"
                                    >
                                        <Icon size={18} className="shrink-0 text-neutral-500" />
                                        <span className="truncate">{hit.title}</span>
                                        {hit.detail && (
                                            <span className="ml-auto truncate text-2xs text-neutral-400">
                                                {hit.detail}
                                            </span>
                                        )}
                                    </CommandItem>
                                );
                            })}
                        </CommandGroup>
                    )
                )}

                {Object.entries(groupedItems).map(([category, items], idx) => {
                    if (items.length === 0) return null;
                    const colors = getCategoryColors(category as SidebarCategory);

                    return (
                        <React.Fragment key={category}>
                            {idx > 0 && <CommandSeparator />}
                            <CommandGroup
                                heading={
                                    <span className={cn('font-semibold', colors.text)}>
                                        {categoryLabels[category] || category}
                                    </span>
                                }
                            >
                                {items.flatMap(renderItem)}
                            </CommandGroup>
                        </React.Fragment>
                    );
                })}

                {/* Settings — every screen individually searchable, grouped by domain */}
                {sidebarItems.some((item) => item.id === 'settings') &&
                    SETTINGS_DOMAIN_ORDER.map((domain) => {
                        const entries = settingsByDomain.get(domain);
                        if (!entries || entries.length === 0) return null;
                        return (
                            <React.Fragment key={`settings-${domain}`}>
                                <CommandSeparator />
                                <CommandGroup
                                    heading={
                                        <span className="font-semibold text-neutral-500">
                                            {t('settingsDomainHeading', { domain })}
                                        </span>
                                    }
                                >
                                    {entries.map((entry) => {
                                        const Icon = SETTINGS_TAB_ICONS[entry.tab] || GearSix;
                                        return (
                                            <CommandItem
                                                key={entry.tab}
                                                value={`${entry.value} ${(entry.keywords ?? []).join(' ')} ${domain} ${entry.group} settings`}
                                                onSelect={() => handleSettingsSelect(entry)}
                                                className="gap-3 px-3 py-2.5"
                                            >
                                                <Icon
                                                    size={18}
                                                    weight="regular"
                                                    className="shrink-0 text-neutral-400"
                                                />
                                                <span className="flex-1 truncate">
                                                    {entry.value}
                                                </span>
                                                <span className="text-caption text-neutral-400">
                                                    {entry.group}
                                                </span>
                                            </CommandItem>
                                        );
                                    })}
                                </CommandGroup>
                            </React.Fragment>
                        );
                    })}
                {!isQuestion && askGroup}
            </CommandList>
        </CommandDialog>
    );
};
