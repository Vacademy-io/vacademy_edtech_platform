import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { useToast } from '@/hooks/use-toast';
import { getInstituteId } from '@/constants/helper';
import { createBlogDestination } from '../../-services/blog-destinations-service';
import { addEngine, type BlogEngineSummary } from '../../-services/blog-topics-api';
import { errorText } from './WebsiteConnectionCard';

/**
 * Blog engine → "+ Add website": one step for the person: the website's name
 * and blog address. It creates the website and its own blog engine together;
 * the page then opens that website's tab with "Connect your website".
 */

interface AddWebsiteDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onAdded: (engine: BlogEngineSummary) => void;
}

export const AddWebsiteDialog = ({ open, onOpenChange, onAdded }: AddWebsiteDialogProps) => {
    const instituteId = getInstituteId();
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const [name, setName] = useState('');
    const [blogUrl, setBlogUrl] = useState('');

    const add = useMutation({
        mutationFn: async () => {
            const site = await createBlogDestination(instituteId!, { name: name.trim(), blog_url: blogUrl.trim() });
            return addEngine(site.id);
        },
        onSuccess: (engine) => {
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
            queryClient.invalidateQueries({ queryKey: ['catalogue-blog-destinations', instituteId] });
            setName('');
            setBlogUrl('');
            onOpenChange(false);
            onAdded(engine);
        },
        onError: (err) =>
            toast({ title: 'Could not add the website', description: errorText(err, 'Please check the details'), variant: 'destructive' }),
    });

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="w-[94vw] max-w-md">
                <DialogHeader>
                    <DialogTitle>Add a website</DialogTitle>
                    <DialogDescription>
                        It gets its own blog engine: posts about what this website sells, published on this website only.
                    </DialogDescription>
                </DialogHeader>
                <form
                    className="flex flex-col gap-4"
                    onSubmit={(e) => {
                        e.preventDefault();
                        add.mutate();
                    }}
                >
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="aw-name">Website name</Label>
                        <Input id="aw-name" value={name} onChange={(e) => setName(e.target.value)} placeholder="e.g. Your brand" required />
                    </div>
                    <div className="flex flex-col gap-1.5">
                        <Label htmlFor="aw-url">Blog address</Label>
                        <Input
                            id="aw-url"
                            value={blogUrl}
                            onChange={(e) => setBlogUrl(e.target.value)}
                            placeholder="https://yourdomain.com/blog"
                            required
                        />
                        <p className="text-xs text-neutral-500">
                            Where the posts should appear on your website. Each post gets its own page under this address.
                        </p>
                    </div>
                    <div className="flex justify-end gap-2">
                        <MyButton type="button" buttonType="secondary" scale="medium" onClick={() => onOpenChange(false)}>
                            Cancel
                        </MyButton>
                        <MyButton type="submit" buttonType="primary" scale="medium" disable={add.isPending}>
                            {add.isPending ? 'Adding…' : 'Add website'}
                        </MyButton>
                    </div>
                </form>
            </DialogContent>
        </Dialog>
    );
};
