import React, { useState, useCallback, useEffect, useRef } from 'react';
import { UploadFileInS3, getPublicUrl } from '@/services/upload_file';
import { addEmailAsset, getEmailAssets, EmailAsset } from '@/services/email-assets-service';
import { getUserId } from '@/utils/userDetails';
import { getInstituteId } from '@/constants/helper';
import { toast } from 'sonner';
import { ArrowsClockwise, CircleNotch, UploadSimple, X } from '@phosphor-icons/react';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { buttonVariants } from '@/components/ui/button';
import { cn } from '@/lib/utils';

const FIELD =
    'h-9 rounded-lg border border-neutral-300 bg-white px-3 text-body text-neutral-900 placeholder:text-neutral-500 focus:outline-none focus-visible:border-primary-500 focus-visible:ring-2 focus-visible:ring-ring';

const ICON_BUTTON =
    'flex size-8 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-800 disabled:opacity-50';

export interface AssetImage {
    id: string;
    name: string;
    url: string;
    thumbnail: string;
    category: string;
    description?: string;
    createdAt?: string;
    createdBy?: string;
}

interface AssetPickerProps {
    isOpen: boolean;
    onClose: () => void;
    onSelect: (imageUrl: string) => void;
}

// Transform API response to AssetImage format
const transformEmailAssetToAssetImage = (asset: EmailAsset): AssetImage => ({
    id: asset.id,
    name: asset.name,
    url: asset.data,
    thumbnail: asset.data, // Use the same URL for thumbnail
    category: 'Email Assets',
    description: asset.description,
    createdAt: asset.created_at_iso,
    createdBy: asset.created_by,
});

const AssetPicker: React.FC<AssetPickerProps> = ({ isOpen, onClose, onSelect }) => {
    const [assets, setAssets] = useState<AssetImage[]>([]);
    const [selectedCategory, setSelectedCategory] = useState<string>('All');
    const [searchQuery, setSearchQuery] = useState('');
    const [isUploading, setIsUploading] = useState(false);
    const [isLoading, setIsLoading] = useState(false);
    const [error, setError] = useState<string | null>(null);
    
    // Track request ID to handle race conditions
    const requestIdRef = useRef<number>(0);
    // Track if component is mounted to prevent state updates after unmount
    const isMountedRef = useRef<boolean>(true);

    // Reset state when modal opens and load assets
    useEffect(() => {
        if (isOpen) {
            // Reset filters when modal opens to ensure all assets are shown
            setSearchQuery('');
            setSelectedCategory('All');
            setError(null);
            loadAssets();
        }
        
        // Cleanup function - increment request ID to invalidate any pending requests
        return () => {
            requestIdRef.current += 1;
        };
    }, [isOpen]);

    // Track mounted state
    useEffect(() => {
        isMountedRef.current = true;
        return () => {
            isMountedRef.current = false;
        };
    }, []);

    const loadAssets = async () => {
        // Increment request ID to track this specific request
        const currentRequestId = ++requestIdRef.current;
        
        setIsLoading(true);
        setError(null);
        
        try {
            const emailAssets = await getEmailAssets();
            
            // Only update state if this is still the latest request and component is mounted
            if (currentRequestId === requestIdRef.current && isMountedRef.current) {
                const transformedAssets = emailAssets.map(transformEmailAssetToAssetImage);
                console.log('Loaded assets:', transformedAssets.length, 'for request:', currentRequestId);
                setAssets(transformedAssets);
            } else {
                console.log('Discarding stale response for request:', currentRequestId, 'current:', requestIdRef.current);
            }
        } catch (err) {
            // Only update error state if this is still the latest request
            if (currentRequestId === requestIdRef.current && isMountedRef.current) {
                console.error('Failed to load email assets:', err);
                setError(err instanceof Error ? err.message : 'Failed to load assets');
                toast.error('Failed to load assets. Please try again.');
            }
        } finally {
            // Only update loading state if this is still the latest request
            if (currentRequestId === requestIdRef.current && isMountedRef.current) {
                setIsLoading(false);
            }
        }
    };

    // Get all categories
    const categories = ['All', ...new Set(assets.map((a) => a.category))];

    // Filter assets based on category and search
    const filteredAssets = assets.filter((asset) => {
        const matchesCategory = selectedCategory === 'All' || asset.category === selectedCategory;
        const matchesSearch = asset.name.toLowerCase().includes(searchQuery.toLowerCase());
        return matchesCategory && matchesSearch;
    });

    // Handle file upload
    const handleUpload = useCallback(
        async (event: React.ChangeEvent<HTMLInputElement>) => {
            const files = event.target.files;
            if (!files || files.length === 0) return;

            setIsUploading(true);

            const userId = getUserId();
            const instituteId = getInstituteId();

            if (!userId || !instituteId) {
                toast.error('Missing user credentials. Please refresh and try again.');
                setIsUploading(false);
                return;
            }

            const newAssets: AssetImage[] = [];

            try {
                for (let i = 0; i < files.length; i++) {
                    const file = files[i];
                    if (!file || !file.type.startsWith('image/')) continue;

                    // Upload to S3
                    const fileId = await UploadFileInS3(
                        file,
                        () => {},
                        userId,
                        'EMAIL_TEMPLATES',
                        instituteId,
                        true // Get public URL
                    );

                    if (!fileId) {
                        console.error('Failed to upload file:', file.name);
                        toast.error(`Failed to upload ${file.name}`);
                        continue;
                    }

                    const publicUrl = await getPublicUrl(fileId);
                    if (!publicUrl) {
                        console.error('Failed to get public URL for file:', file.name);
                        toast.error(`Failed to get URL for ${file.name}`);
                        continue;
                    }

                    // Save asset to API (system files)
                    const assetName = file.name.replace(/\.[^/.]+$/, '');
                    try {
                        const result = await addEmailAsset(publicUrl, assetName, `Uploaded on ${new Date().toLocaleDateString()}`);
                        
                        const newAsset: AssetImage = {
                            id: result.id,
                            name: assetName,
                            url: publicUrl,
                            thumbnail: publicUrl,
                            category: 'Email Assets',
                        };

                        newAssets.push(newAsset);
                    } catch (apiError) {
                        console.error('Failed to save asset to API:', apiError);
                        toast.error(`Failed to save ${file.name} to library`);
                    }
                }

                // Update local state with new assets
                if (newAssets.length > 0) {
                    setAssets((prev) => [...prev, ...newAssets]);
                    toast.success(`${newAssets.length} image${newAssets.length > 1 ? 's' : ''} uploaded`);
                }
            } catch (error) {
                console.error('Error uploading files:', error);
                toast.error('Failed to upload some images. Please try again.');
            } finally {
                setIsUploading(false);
                event.target.value = '';
            }
        },
        []
    );

    // Handle image selection
    const handleSelect = useCallback(
        (imageUrl: string) => {
            onSelect(imageUrl);
            onClose();
        },
        [onSelect, onClose]
    );

    // Handle refresh - reset filters and reload
    const handleRefresh = useCallback(() => {
        setSearchQuery('');
        setSelectedCategory('All');
        loadAssets();
    }, []);

    if (!isOpen) return null;

    return (
        <div
            className="fixed inset-0 flex items-center justify-center bg-neutral-900/40 p-4"
            style={{ zIndex: 10000 }}
            onClick={onClose}
        >
            <div
                role="dialog"
                aria-modal="true"
                aria-label="Images for emails"
                className="flex max-h-dialog-tall w-full max-w-4xl flex-col overflow-hidden rounded-xl bg-white shadow-xl"
                onClick={(e) => e.stopPropagation()}
            >
                <div className="flex items-start justify-between gap-3 border-b border-neutral-200 py-4 pe-4 ps-6">
                    <div>
                        <h2 className="text-h3 text-neutral-900">Images for emails</h2>
                        <p className="text-body text-neutral-600">
                            Shared by all email templates of your institute.
                        </p>
                    </div>
                    <div className="flex items-center gap-1">
                        <button
                            type="button"
                            className={ICON_BUTTON}
                            onClick={handleRefresh}
                            disabled={isLoading}
                            aria-label="Load again"
                            title="Load again"
                        >
                            <ArrowsClockwise size={18} />
                        </button>
                        <button
                            type="button"
                            className={ICON_BUTTON}
                            onClick={onClose}
                            aria-label="Close"
                        >
                            <X size={18} />
                        </button>
                    </div>
                </div>

                <div className="flex flex-wrap items-center gap-2 px-6 pt-4">
                    <input
                        type="search"
                        placeholder="Search images"
                        aria-label="Search images"
                        value={searchQuery}
                        onChange={(e) => setSearchQuery(e.target.value)}
                        className={cn(FIELD, 'min-w-48 flex-1')}
                    />
                    <select
                        value={selectedCategory}
                        aria-label="Kind of image"
                        onChange={(e) => setSelectedCategory(e.target.value)}
                        className={cn(FIELD, 'cursor-pointer')}
                    >
                        {categories.map((cat) => (
                            <option key={cat} value={cat}>
                                {cat}
                            </option>
                        ))}
                    </select>
                    <label
                        className={cn(
                            buttonVariants(),
                            'h-9 cursor-pointer px-3.5 text-body',
                            isUploading && 'pointer-events-none opacity-50'
                        )}
                    >
                        {isUploading ? (
                            <CircleNotch className="size-4 animate-spin" />
                        ) : (
                            <UploadSimple size={16} />
                        )}
                        {isUploading ? 'Uploading...' : 'Upload images'}
                        <input
                            type="file"
                            accept="image/*,.gif"
                            multiple
                            onChange={handleUpload}
                            className="hidden"
                            disabled={isUploading}
                        />
                    </label>
                </div>

                <div className="grid min-h-72 flex-1 auto-rows-max grid-cols-2 gap-3 overflow-y-auto p-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
                    {isLoading ? (
                        <div className="col-span-full flex items-center justify-center gap-2 py-16 text-body text-neutral-600">
                            <CircleNotch className="size-5 animate-spin" />
                            Loading images...
                        </div>
                    ) : error ? (
                        <ErrorState
                            className="col-span-full"
                            message={error}
                            onRetry={handleRefresh}
                        />
                    ) : filteredAssets.length === 0 ? (
                        <EmptyState
                            className="col-span-full"
                            title={searchQuery ? 'No image matches' : 'No images yet'}
                            description={
                                searchQuery
                                    ? 'Try another word, or clear the search.'
                                    : 'Upload your logo, a banner or photos, and use them in any email.'
                            }
                        />
                    ) : (
                        filteredAssets.map((asset) => (
                            <button
                                key={asset.id}
                                type="button"
                                className="flex min-w-0 flex-col rounded-lg border border-neutral-200 bg-white p-2 text-start transition-colors hover:border-primary-300 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                                onClick={() => handleSelect(asset.url)}
                            >
                                <span className="block aspect-[4/3] w-full overflow-hidden rounded-md bg-neutral-100">
                                    <img
                                        src={asset.thumbnail}
                                        alt={asset.name}
                                        className="size-full object-cover"
                                        onError={(e) => {
                                            (e.target as HTMLImageElement).style.visibility =
                                                'hidden';
                                        }}
                                    />
                                </span>
                                <span
                                    className="mt-2 w-full truncate text-body font-medium text-neutral-900"
                                    title={asset.name}
                                >
                                    {asset.name}
                                </span>
                                <span className="w-full truncate text-caption text-neutral-600">
                                    {asset.createdBy
                                        ? `${asset.category} · ${asset.createdBy}`
                                        : asset.category}
                                </span>
                            </button>
                        ))
                    )}
                </div>

                <p className="border-t border-neutral-200 px-6 py-3 text-caption text-neutral-600">
                    {filteredAssets.length} {filteredAssets.length === 1 ? 'image' : 'images'}
                </p>
            </div>
        </div>
    );
};

export default AssetPicker;
