import {
    Alarm,
    ArrowsClockwise,
    Bell,
    Books,
    CalendarBlank,
    ChartBar,
    ChatCircle,
    CheckCircle,
    ClipboardText,
    Coins,
    Confetti,
    CreditCard,
    Door,
    EnvelopeSimple,
    FileText,
    FilmSlate,
    FloppyDisk,
    FunnelSimple,
    Gear,
    GitBranch,
    Globe,
    GraduationCap,
    HandPalm,
    Handshake,
    HandWaving,
    Hourglass,
    type Icon,
    IdentificationCard,
    Lightning,
    LinkSimple,
    MagnifyingGlass,
    Megaphone,
    NotePencil,
    Package,
    PaperPlaneTilt,
    PencilSimpleLine,
    Phone,
    Prohibit,
    Question,
    RadioButton,
    Receipt,
    Record,
    Repeat,
    ShoppingCart,
    Star,
    Tag,
    Thermometer,
    Timer,
    TrendUp,
    Trophy,
    UserMinus,
    UsersThree,
    VideoCamera,
    Warning,
    Wrench,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { cn } from '@/lib/utils';

/** Keys are written without the emoji variation selector (U+FE0F). */
const ICONS: Record<string, Icon> = {
    '✅': CheckCircle,
    '⚠': Warning,
    '📝': NotePencil,
    '🎓': GraduationCap,
    '📊': ChartBar,
    '📅': CalendarBlank,
    '📚': Books,
    '🎥': VideoCamera,
    '📹': VideoCamera,
    '⏳': Hourglass,
    '🛒': ShoppingCart,
    '👋': HandWaving,
    '🚷': UserMinus,
    '🔁': Repeat,
    '🔔': Bell,
    '📈': TrendUp,
    '❓': Question,
    '⭐': Star,
    '✍': PencilSimpleLine,
    '📦': Package,
    '🚫': Prohibit,
    '💌': EnvelopeSimple,
    '📧': EnvelopeSimple,
    '✉': EnvelopeSimple,
    '⏰': Alarm,
    '🎉': Confetti,
    '🔴': Record,
    '📩': PaperPlaneTilt,
    '📨': PaperPlaneTilt,
    '🤝': Handshake,
    '🚪': Door,
    '💰': Coins,
    '🪪': IdentificationCard,
    '🛑': HandPalm,
    '🙋': HandPalm,
    '👨‍👩‍👧': UsersThree,
    '👪': UsersThree,
    '🎬': FilmSlate,
    '🧾': Receipt,
    '📞': Phone,
    '💳': CreditCard,
    '📣': Megaphone,
    '🔄': ArrowsClockwise,
    '🏆': Trophy,
    '📋': ClipboardText,
    '🔗': LinkSimple,
    '🔀': GitBranch,
    '⚡': Lightning,
    '🔍': MagnifyingGlass,
    '🔎': MagnifyingGlass,
    '⚙': Gear,
    '💬': ChatCircle,
    '🤖': AiMark,
    '⏱': Timer,
    '🔽': FunnelSimple,
    '🏷': Tag,
    '🌡': Thermometer,
    '📄': FileText,
    '🔘': RadioButton,
    '🌐': Globe,
    '💾': FloppyDisk,
    '🔧': Wrench,
};

const plain = (of: string) => of.replace(/\uFE0F/g, '').trim();

export const hasGlyph = (of: string) => plain(of) in ICONS;

interface GlyphProps {
    /** The emoji that the data uses as an icon. */
    of?: string | null;
    className?: string;
}

/**
 * Draws the house line icon for an emoji that our data uses as an icon: automation recipes,
 * workflow steps, chatbot steps. The data keeps its emoji (part of it is saved on the server);
 * only the drawing changes. An emoji that has no line icon yet is shown as it is.
 */
export function Glyph({ of, className }: GlyphProps) {
    if (!of)
        return (
            <Question aria-hidden className={cn('size-5 shrink-0 text-neutral-500', className)} />
        );
    const Line = ICONS[plain(of)];
    if (!Line) {
        return (
            <span aria-hidden className="shrink-0 leading-none">
                {of}
            </span>
        );
    }
    return <Line aria-hidden className={cn('size-5 shrink-0 text-neutral-500', className)} />;
}
