/* eslint-disable */
// @ts-nocheck
import React from 'react';
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogFooter } from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import { Copy } from '@phosphor-icons/react';
import { toast } from 'sonner';

interface TranscriptModalProps {
    isOpen: boolean;
    onClose: () => void;
    transcriptText: string;
}

export const TranscriptModal: React.FC<TranscriptModalProps> = ({ isOpen, onClose, transcriptText }) => {

    const handleCopy = () => {
        if (transcriptText) {
            navigator.clipboard.writeText(transcriptText);
            toast.success("Transcript copied to clipboard");
        }
    };

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="flex h-[70vh] flex-col gap-4 sm:max-w-xl">
                <DialogHeader>
                    <DialogTitle>Audio Transcript</DialogTitle>
                </DialogHeader>
                <div className="min-h-0 flex-1 overflow-y-auto rounded-lg border border-neutral-200 p-4">
                    <p className="whitespace-pre-wrap text-body text-neutral-800">
                        {transcriptText || 'No content.'}
                    </p>
                </div>
                <DialogFooter>
                    <Button variant="outline" onClick={onClose}>Close</Button>
                    <Button onClick={handleCopy} disabled={!transcriptText}>
                        <Copy className="size-4" />
                        Copy Text
                    </Button>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
};
