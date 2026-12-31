import { createFileRoute } from '@tanstack/react-router';
import { z } from 'zod';
import { DemoSignup } from './signup/-components/DemoSignup';
import { utmContext, utmSearchSchema } from './signup/-services/utm-search';

const searchSchema = z.object({
    product: z.string().optional(),
    source: z.string().optional(),
    campaign: z.string().optional(),
    ...utmSearchSchema,
});

/** Evalezy one-screen demo (evalezy.vacademy.io/demo): name, email, phone, the email code, then the app. */
export const Route = createFileRoute('/demo')({
    validateSearch: searchSchema,
    component: DemoPage,
});

function DemoPage() {
    const search = Route.useSearch();
    return (
        <DemoSignup
            context={{
                product: search.product || 'evalezy',
                source: search.source || search.utm_source || 'demo',
                campaign: search.campaign || search.utm_campaign,
                ...utmContext(search),
            }}
        />
    );
}
