import { useTheme } from 'next-themes';
import { Toaster as Sonner } from 'sonner';

type ToasterProps = React.ComponentProps<typeof Sonner>;

const Toaster = ({ ...props }: ToasterProps) => {
    const { theme = 'system' } = useTheme();

    return (
        <Sonner
            theme={theme as ToasterProps['theme']}
            position="top-center"
            className="toaster group z-[9999]"
            toastOptions={{
                classNames: {
                    toast: 'group toast group-[.toaster]:rounded-lg group-[.toaster]:border-border group-[.toaster]:bg-white group-[.toaster]:text-neutral-900 group-[.toaster]:shadow-lg',
                    description: 'group-[.toast]:text-neutral-600',
                    actionButton:
                        'group-[.toast]:bg-primary-solid group-[.toast]:text-primary-foreground',
                    cancelButton: 'group-[.toast]:bg-muted group-[.toast]:text-muted-foreground',
                },
            }}
            {...props}
        />
    );
};

export { Toaster };
