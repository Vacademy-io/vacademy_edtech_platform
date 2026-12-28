import React, { useState } from 'react';
import { Check, FunnelSimple } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { Button } from '@/components/ui/button';
import { MyButton } from '@/components/design-system/button';
import {
    Command,
    CommandEmpty,
    CommandGroup,
    CommandInput,
    CommandItem,
    CommandList,
} from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';

export type SessionTeacher = {
    id: string;
    name: string;
    email: string;
    /** How many sessions of this course the teacher is assigned to. */
    sessionCount: number;
};

/** One teacher per id, from every level of every session, with the sessions they hold. */
export function collectSessionTeachers(
    sessions: {
        sessionDetails: { id: string };
        levelDetails: { instructors?: { id: string; name: string; email: string }[] }[];
    }[]
): { teachers: SessionTeacher[]; sessionIdsByTeacher: Map<string, Set<string>> } {
    const byId = new Map<string, { name: string; email: string }>();
    const sessionIdsByTeacher = new Map<string, Set<string>>();
    for (const session of sessions) {
        for (const level of session.levelDetails ?? []) {
            for (const inst of level.instructors ?? []) {
                if (!inst?.id) continue;
                if (!byId.has(inst.id)) byId.set(inst.id, { name: inst.name, email: inst.email });
                const ids = sessionIdsByTeacher.get(inst.id) ?? new Set<string>();
                ids.add(session.sessionDetails.id);
                sessionIdsByTeacher.set(inst.id, ids);
            }
        }
    }
    const teachers = [...byId.entries()]
        .map(([id, t]) => ({
            id,
            name: t.name || t.email,
            email: t.email,
            sessionCount: sessionIdsByTeacher.get(id)?.size ?? 0,
        }))
        .sort((a, b) => a.name.localeCompare(b.name));
    return { teachers, sessionIdsByTeacher };
}

interface SessionTeacherFilterProps {
    teachers: SessionTeacher[];
    selected: string[];
    onChange: (ids: string[]) => void;
    teacherTerm: string;
    sessionTermPlural: string;
    disabled?: boolean;
    /**
     * Set when the picker sits inside a Dialog. The Dialog's scroll lock (react-remove-scroll)
     * cancels wheel and touch scrolling on this portalled list, so those events are kept here.
     * The popover stays non-modal: a modal one turns off pointer events on the page, and the
     * click that closes it then lands on <html>, which other outside-click handlers (e.g. the
     * learner side panel) read as a click outside everything.
     */
    inDialog?: boolean;
}

/**
 * Funnel button in the session picker's search row: pick teachers to list only their sessions.
 * It sits inside the picker's cmdk list, so key presses are kept here; otherwise Enter on the
 * button or in the teacher search would also pick the highlighted session.
 */
export function SessionTeacherFilter({
    teachers,
    selected,
    onChange,
    teacherTerm,
    sessionTermPlural,
    disabled = false,
    inDialog = false,
}: SessionTeacherFilterProps) {
    const [open, setOpen] = useState(false);
    const active = selected.length > 0;
    const title = `Filter by ${teacherTerm.toLocaleLowerCase()}`;

    const toggle = (id: string) =>
        onChange(selected.includes(id) ? selected.filter((s) => s !== id) : [...selected, id]);
    const keepKeysHere = (e: React.KeyboardEvent) => e.stopPropagation();
    const keepScrollHere = inDialog
        ? {
              onWheel: (e: React.WheelEvent) => e.stopPropagation(),
              onTouchMove: (e: React.TouchEvent) => e.stopPropagation(),
          }
        : {};

    return (
        <Popover open={open && !disabled} onOpenChange={setOpen}>
            <PopoverTrigger asChild>
                <Button
                    type="button"
                    variant="outline"
                    size="icon"
                    disabled={disabled}
                    title={title}
                    aria-label={title}
                    onKeyDown={keepKeysHere}
                    className={cn(
                        'relative size-7 shrink-0 rounded-md',
                        active && 'border-primary-400 bg-primary-50 text-primary-500'
                    )}
                >
                    <FunnelSimple className="size-4" weight={active ? 'bold' : 'regular'} />
                    {active && (
                        <span className="absolute -right-1 -top-1 flex size-4 items-center justify-center rounded-full bg-primary-500 text-2xs font-semibold leading-none text-white">
                            {selected.length}
                        </span>
                    )}
                </Button>
            </PopoverTrigger>
            <PopoverContent
                className="w-72 p-0"
                align="end"
                collisionPadding={8}
                onKeyDown={keepKeysHere}
                {...keepScrollHere}
            >
                <div className="flex items-center justify-between border-b px-3 py-2">
                    <span className="text-sm font-medium text-gray-800">{title}</span>
                    {active && (
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            className="h-auto px-0 !text-primary-500 hover:underline sm:min-w-0"
                            onClick={() => onChange([])}
                        >
                            Clear
                        </MyButton>
                    )}
                </div>
                <Command>
                    <CommandInput placeholder={`Search ${teacherTerm.toLocaleLowerCase()}`} />
                    <CommandList>
                        <CommandEmpty>No match</CommandEmpty>
                        <CommandGroup className="max-h-64 overflow-auto">
                            {teachers.map((t) => {
                                const isOn = selected.includes(t.id);
                                return (
                                    <CommandItem
                                        key={t.id}
                                        value={`${t.name} ${t.id}`}
                                        keywords={[t.email]}
                                        onSelect={() => toggle(t.id)}
                                    >
                                        <span
                                            className={cn(
                                                'mr-2 flex size-4 shrink-0 items-center justify-center rounded-sm border',
                                                isOn
                                                    ? 'border-primary-500 bg-primary-500 text-white'
                                                    : 'border-gray-300'
                                            )}
                                        >
                                            {isOn && <Check className="size-3" weight="bold" />}
                                        </span>
                                        <span className="flex min-w-0 flex-col">
                                            <span className="truncate">{t.name}</span>
                                            <span className="text-caption text-neutral-400">
                                                {t.sessionCount}{' '}
                                                {sessionTermPlural.toLocaleLowerCase()}
                                            </span>
                                        </span>
                                    </CommandItem>
                                );
                            })}
                        </CommandGroup>
                    </CommandList>
                </Command>
            </PopoverContent>
        </Popover>
    );
}
