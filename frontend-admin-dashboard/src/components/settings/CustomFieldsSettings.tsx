import React, { useState, useEffect } from 'react';

import {
    Eye,
    EyeSlash,
    PencilSimple,
    Plus,
    X,
    Users,
    User,
    Trash,
    FolderPlus,
    DotsSixVertical,
    CircleNotch,
    WarningCircle,
    CheckCircle,
} from '@phosphor-icons/react';
import {
    DndContext,
    closestCenter,
    KeyboardSensor,
    PointerSensor,
    useSensor,
    useSensors,
    DragEndEvent,
} from '@dnd-kit/core';
import {
    arrayMove,
    SortableContext,
    sortableKeyboardCoordinates,
    verticalListSortingStrategy,
} from '@dnd-kit/sortable';
import { useSortable } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

// Shadcn UI Components
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Checkbox } from '@/components/ui/checkbox';
import { Switch } from '@/components/ui/switch';
import {
    Dialog,
    DialogContent,
    DialogHeader,
    DialogTitle,
    DialogFooter,
} from '@/components/ui/dialog';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '../design-system/button';

// Import service functions and types
import {
    getCustomFieldSettings,
    getSystemFieldDefaultLabel,
    saveCustomFieldSettings,
    createTempCustomField,
    CUSTOM_FIELD_TYPES,
    type CustomFieldType,
    type CustomFieldSettingsData,
    type CustomField as ServiceCustomField,
    type FixedField as ServiceFixedField,
    type FieldGroup as ServiceFieldGroup,
    type GroupField as ServiceGroupField,
    type FieldVisibility as ServiceFieldVisibility,
    type SystemField as ServiceSystemField,
} from '@/services/custom-field-settings';
import { SystemToCustomFieldMapping } from './SystemToCustomFieldMapping';
import { CustomFieldDeleteDialog } from './CustomFieldDeleteDialog';
import { NameSplitToggle } from './NameSplitToggle';
import { getInstituteId } from '@/constants/helper';
import { toast } from 'sonner';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { actionName } from '@/lib/action-names';

// Use service types for the component
type FieldVisibility = ServiceFieldVisibility;
type CustomField = ServiceCustomField;
type FixedField = ServiceFixedField;
type FieldGroup = ServiceFieldGroup;
type GroupField = ServiceGroupField;
type SystemField = ServiceSystemField;

// Custom Fields Revamp (2026-04): only the three admin-side locations remain.
// Per-feature visibility (Invite, Enroll Request, Assessment, Live Session,
// Campaign, Enquiry) is now controlled by the picker inside each feature's
// own create/edit dialog and is persisted as institute_custom_fields rows
// with the matching `type` and `type_id`.
const getVisibilityLabels = () => {
    const learnerLabel = getTerminology(RoleTerms.Learner, SystemTerms.Learner);
    return [
        { key: 'learnersList', label: `${learnerLabel}'s List`, icon: Users },
        { key: 'learnerEnrollment', label: `${learnerLabel}'s Enrollment`, icon: Users },
        { key: 'learnerProfile', label: `${learnerLabel} Profile`, icon: User },
    ];
};
const visibilityLabels = getVisibilityLabels();

// Sortable Item Components
interface SortableItemProps {
    id: string;
    children: React.ReactNode;
    disabled?: boolean;
}

const SortableItem: React.FC<SortableItemProps> = ({ id, children, disabled = false }) => {
    const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
        id,
        disabled,
    });

    const style = {
        transform: CSS.Transform.toString(transform),
        transition,
        opacity: isDragging ? 0.8 : 1,
        zIndex: isDragging ? 10 : 1,
    };

    return (
        <div ref={setNodeRef} style={style} className={`relative ${isDragging ? 'shadow-lg' : ''}`}>
            <div className="flex items-center gap-2">
                {!disabled && (
                    <Button
                        variant="ghost"
                        size="sm"
                        className="flex cursor-grab items-center justify-center p-1 text-gray-400 transition-colors hover:text-gray-600 active:cursor-grabbing"
                        {...attributes}
                        {...listeners}
                        title="Drag to reorder"
                    >
                        <DotsSixVertical className="size-4" />
                    </Button>
                )}
                <div className="flex-1">{children}</div>
            </div>
        </div>
    );
};

// Sortable Table Row Component for system fields
interface SortableTableRowProps {
    id: string;
    children: React.ReactNode;
    disabled?: boolean;
}

const SortableTableRow: React.FC<SortableTableRowProps> = ({ id, children, disabled = false }) => {
    const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
        id,
        disabled,
    });

    const style = {
        transform: CSS.Transform.toString(transform),
        transition,
        opacity: isDragging ? 0.8 : 1,
        zIndex: isDragging ? 10 : 1,
    };

    return (
        <TableRow
            ref={setNodeRef}
            style={style}
            className={`${isDragging ? '' : ''}`}
            {...attributes}
        >
            <TableCell className="text-center">
                <div
                    className={`flex items-center justify-center p-1 transition-colors ${
                        disabled
                            ? 'cursor-not-allowed text-gray-300'
                            : 'cursor-grab text-gray-400 hover:text-gray-600 active:cursor-grabbing'
                    }`}
                    {...(!disabled ? listeners : {})}
                    title={disabled ? 'This field cannot be reordered' : 'Drag to reorder'}
                >
                    <DotsSixVertical className="size-4" />
                </div>
            </TableCell>
            {children}
        </TableRow>
    );
};

const CustomFieldsSettings: React.FC = () => {
    // State for settings data
    const [systemFields, setSystemFields] = useState<SystemField[]>([]);
    const [fixedFields, setFixedFields] = useState<FixedField[]>([]);
    const [instituteFields, setInstituteFields] = useState<CustomField[]>([]);
    const [customFields, setCustomFields] = useState<CustomField[]>([]);
    const [fieldGroups, setFieldGroups] = useState<FieldGroup[]>([]);

    // Loading and error states
    const [isLoading, setIsLoading] = useState(true);
    const [isSaving, setIsSaving] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [saveMessage, setSaveMessage] = useState<string | null>(null);

    // UI states
    const [showAddModal, setShowAddModal] = useState(false);
    const [showGroupModal, setShowGroupModal] = useState(false);
    const [selectedFields, setSelectedFields] = useState<Set<string>>(new Set());

    // Cascade-delete dialog state
    const [deleteDialogOpen, setDeleteDialogOpen] = useState(false);
    const [deleteDialogFieldId, setDeleteDialogFieldId] = useState('');
    const [deleteDialogFieldName, setDeleteDialogFieldName] = useState('');
    const [newGroup, setNewGroup] = useState<Partial<FieldGroup>>({
        name: '',
        fields: [],
    });
    const [newField, setNewField] = useState<Partial<CustomField>>({
        name: '',
        type: 'text',
        options: [],
        defaultValue: '',
        fieldConfig: undefined,
        required: false,
        visibility: {
            learnersList: false,
            learnerEnrollment: false,
            learnerProfile: false,
        },
    });

    // Load settings on component mount
    useEffect(() => {
        loadSettings();
    }, []);

    const loadSettings = async () => {
        try {
            setIsLoading(true);
            setError(null);

            localStorage.removeItem('custom-field-settings-cache');

            // IMPORTANT: Always force refresh to get latest UUIDs from backend
            const settings = await getCustomFieldSettings(true); // Force API call

            setSystemFields(settings.systemFields || []);
            setFixedFields(settings.fixedFields);
            setInstituteFields(settings.instituteFields);
            setCustomFields(settings.customFields);
            setFieldGroups(settings.fieldGroups);
        } catch (err) {
            console.error('❌ [DEBUG] Error loading custom field settings:', err);
            const errorMessage =
                err instanceof Error ? err.message : 'Failed to load settings. Please try again.';
            setError(errorMessage);
        } finally {
            setIsLoading(false);
        }
    };

    // Drag and Drop sensors
    const sensors = useSensors(
        useSensor(PointerSensor),
        useSensor(KeyboardSensor, {
            coordinateGetter: sortableKeyboardCoordinates,
        })
    );

    // Drag End Handler
    const handleDragEnd = (event: DragEndEvent) => {
        const { active, over } = event;

        if (!over || active.id === over.id) {
            return;
        }

        // Determine which list contains the dragged item
        const activeId = active.id as string;
        const overId = over.id as string;

        // Handle system fields reordering
        const systemFieldKeys = systemFields.map((field) => field.key);
        if (systemFieldKeys.includes(activeId)) {
            const oldIndex = systemFields.findIndex((field) => field.key === activeId);
            const newIndex = systemFields.findIndex((field) => field.key === overId);

            if (oldIndex !== -1 && newIndex !== -1) {
                const reorderedFields = arrayMove(systemFields, oldIndex, newIndex);
                // Update order property after reordering
                const updatedFields = reorderedFields.map((field, index) => ({
                    ...field,
                    order: index + 1,
                }));
                setSystemFields(updatedFields);
            }
            return;
        }

        // Handle fixed/system fields reordering
        const fixedFieldIds = fixedFields.map((field) => field.id);
        if (fixedFieldIds.includes(activeId)) {
            const oldIndex = fixedFields.findIndex((field) => field.id === activeId);
            const newIndex = fixedFields.findIndex((field) => field.id === overId);

            if (oldIndex !== -1 && newIndex !== -1) {
                setFixedFields(arrayMove(fixedFields, oldIndex, newIndex));
            }
            return;
        }

        // Handle institute fields reordering
        const instituteFieldIds = instituteFields.map((field) => field.id);
        if (instituteFieldIds.includes(activeId)) {
            const oldIndex = instituteFields.findIndex((field) => field.id === activeId);
            const newIndex = instituteFields.findIndex((field) => field.id === overId);

            if (oldIndex !== -1 && newIndex !== -1) {
                setInstituteFields(arrayMove(instituteFields, oldIndex, newIndex));
            }
            return;
        }

        // Handle custom fields reordering
        const customFieldIds = customFields.map((field) => field.id);
        if (customFieldIds.includes(activeId)) {
            const oldIndex = customFields.findIndex((field) => field.id === activeId);
            const newIndex = customFields.findIndex((field) => field.id === overId);

            if (oldIndex !== -1 && newIndex !== -1) {
                setCustomFields(arrayMove(customFields, oldIndex, newIndex));
            }
            return;
        }

        // Handle field groups reordering
        const groupIds = fieldGroups.map((group) => group.id);
        if (groupIds.includes(activeId)) {
            const oldIndex = fieldGroups.findIndex((group) => group.id === activeId);
            const newIndex = fieldGroups.findIndex((group) => group.id === overId);

            if (oldIndex !== -1 && newIndex !== -1) {
                setFieldGroups(arrayMove(fieldGroups, oldIndex, newIndex));
            }
            return;
        }

        // Handle fields within a group reordering
        for (const group of fieldGroups) {
            const groupFieldIds = group.fields.map((field) => field.id);
            if (groupFieldIds.includes(activeId)) {
                const oldIndex = group.fields.findIndex((field) => field.id === activeId);
                const newIndex = group.fields.findIndex((field) => field.id === overId);

                if (oldIndex !== -1 && newIndex !== -1) {
                    setFieldGroups((prev) =>
                        prev.map((g) =>
                            g.id === group.id
                                ? { ...g, fields: arrayMove(g.fields, oldIndex, newIndex) }
                                : g
                        )
                    );
                }
                return;
            }
        }
    };

    // Create a combined list of all items for the main container
    const getAllItemIds = () => {
        const allItems = [];

        // Add fixed/system fields
        allItems.push(...fixedFields.map((field) => field.id));

        // Add institute fields
        allItems.push(...instituteFields.map((field) => field.id));

        // Add custom fields
        allItems.push(...customFields.map((field) => field.id));

        // Add field groups
        allItems.push(...fieldGroups.map((group) => group.id));

        return allItems;
    };

    // System Field Handlers
    const handleSystemFieldNameChange = (fieldKey: string, newCustomValue: string) => {
        setSystemFields((prev) =>
            prev.map((field) =>
                field.key === fieldKey ? { ...field, customValue: newCustomValue } : field
            )
        );
    };

    const handleSystemFieldVisibilityToggle = (fieldKey: string) => {
        setSystemFields((prev) =>
            prev.map((field) =>
                field.key === fieldKey ? { ...field, visibility: !field.visibility } : field
            )
        );
    };

    const handleFixedFieldVisibilityChange = (
        fieldId: string,
        visibilityKey: keyof FieldVisibility
    ) => {
        setFixedFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          visibility: {
                              ...field.visibility,
                              [visibilityKey]: !field.visibility[visibilityKey],
                          },
                      }
                    : field
            )
        );
    };

    const handleFixedFieldRequiredChange = (fieldId: string) => {
        setFixedFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          required: !field.required,
                      }
                    : field
            )
        );
    };

    const handleInstituteFieldVisibilityChange = (
        fieldId: string,
        visibilityKey: keyof FieldVisibility
    ) => {
        setInstituteFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          visibility: {
                              ...field.visibility,
                              [visibilityKey]: !field.visibility[visibilityKey],
                          },
                      }
                    : field
            )
        );
    };

    const handleInstituteFieldNameChange = (fieldId: string, newName: string) => {
        setInstituteFields((prev) =>
            prev.map((field) => (field.id === fieldId ? { ...field, name: newName } : field))
        );
    };

    const handleInstituteFieldTypeChange = (fieldId: string, newType: CustomFieldType) => {
        setInstituteFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          type: newType,
                          options: newType === 'dropdown' ? ['Option 1'] : undefined,
                      }
                    : field
            )
        );
    };

    const handleInstituteFieldRequiredChange = (fieldId: string) => {
        setInstituteFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          required: !field.required,
                      }
                    : field
            )
        );
    };

    const handleRemoveInstituteField = (fieldId: string) => {
        setInstituteFields((prev) => prev.filter((field) => field.id !== fieldId));
    };

    const handleCustomFieldVisibilityChange = (
        fieldId: string,
        visibilityKey: keyof FieldVisibility
    ) => {
        setCustomFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          visibility: {
                              ...field.visibility,
                              [visibilityKey]: !field.visibility[visibilityKey],
                          },
                      }
                    : field
            )
        );
    };

    const handleCustomFieldNameChange = (fieldId: string, newName: string) => {
        setCustomFields((prev) =>
            prev.map((field) => (field.id === fieldId ? { ...field, name: newName } : field))
        );
    };

    const handleCustomFieldTypeChange = (fieldId: string, newType: CustomFieldType) => {
        setCustomFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          type: newType,
                          options: newType === 'dropdown' ? ['Option 1'] : undefined,
                      }
                    : field
            )
        );
    };

    const handleCustomFieldRequiredChange = (fieldId: string) => {
        setCustomFields((prev) =>
            prev.map((field) =>
                field.id === fieldId
                    ? {
                          ...field,
                          required: !field.required,
                      }
                    : field
            )
        );
    };

    const handleRemoveCustomField = (fieldId: string) => {
        setCustomFields((prev) => prev.filter((field) => field.id !== fieldId));
    };

    const openDeleteDialog = (fieldId: string, fieldName: string) => {
        setDeleteDialogFieldId(fieldId);
        setDeleteDialogFieldName(fieldName);
        setDeleteDialogOpen(true);
    };

    const handleDeleteDialogComplete = () => {
        loadSettings();
    };

    const handleAddOption = (fieldId: string, optionValue: string) => {
        if (optionValue.trim()) {
            // Check if it's an institute field or custom field
            const isInstituteField = instituteFields.some((field) => field.id === fieldId);
            if (isInstituteField) {
                setInstituteFields((prev) =>
                    prev.map((field) =>
                        field.id === fieldId
                            ? {
                                  ...field,
                                  options: [...(field.options || []), optionValue.trim()],
                              }
                            : field
                    )
                );
            } else {
                setCustomFields((prev) =>
                    prev.map((field) =>
                        field.id === fieldId
                            ? {
                                  ...field,
                                  options: [...(field.options || []), optionValue.trim()],
                              }
                            : field
                    )
                );
            }
        }
    };

    const handleRemoveOption = (fieldId: string, optionIndex: number) => {
        // Check if it's an institute field or custom field
        const isInstituteField = instituteFields.some((field) => field.id === fieldId);
        if (isInstituteField) {
            setInstituteFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId
                        ? {
                              ...field,
                              options: field.options?.filter((_, index) => index !== optionIndex),
                          }
                        : field
                )
            );
        } else {
            setCustomFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId
                        ? {
                              ...field,
                              options: field.options?.filter((_, index) => index !== optionIndex),
                          }
                        : field
                )
            );
        }
    };

    const handleEditOption = (fieldId: string, optionIndex: number, newValue: string) => {
        // Check if it's an institute field or custom field
        const isInstituteField = instituteFields.some((field) => field.id === fieldId);
        if (isInstituteField) {
            setInstituteFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId
                        ? {
                              ...field,
                              options: field.options?.map((option, index) =>
                                  index === optionIndex ? newValue : option
                              ),
                          }
                        : field
                )
            );
        } else {
            setCustomFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId
                        ? {
                              ...field,
                              options: field.options?.map((option, index) =>
                                  index === optionIndex ? newValue : option
                              ),
                          }
                        : field
                )
            );
        }
    };

    const handleAddCustomField = () => {
        if (newField.name && newField.type) {
            // Check for duplicate field names (case-insensitive)
            const newFieldNameLower = newField.name.trim().toLowerCase();

            // Check against all existing field names
            const allExistingFieldNames = [
                ...systemFields.map((f) => f.customValue.toLowerCase()),
                ...fixedFields.map((f) => f.name.toLowerCase()),
                ...instituteFields.map((f) => f.name.toLowerCase()),
                ...customFields.map((f) => f.name.toLowerCase()),
            ];

            // Check if field name already exists
            if (allExistingFieldNames.includes(newFieldNameLower)) {
                toast.error('Field name already exists');
                return; // Don't add the field
            }

            const field = createTempCustomField(
                newField.name,
                newField.type,
                newField.type === 'dropdown' || newField.type === 'radio' || newField.type === 'multi_select' ? newField.options : undefined,
                newField.defaultValue,
                newField.fieldConfig
            );

            // Set visibility and required status
            field.visibility = newField.visibility!;
            field.required = newField.required || false;

            setCustomFields((prev) => [...prev, field]);
            setNewField({
                name: '',
                type: 'text',
                options: [],
                defaultValue: '',
                fieldConfig: undefined,
                required: false,
                visibility: {
                    learnersList: false,
                    learnerEnrollment: false,
                    learnerProfile: false,
                },
            });
            setShowAddModal(false);
        }
    };

    const handleSaveChanges = async () => {
        try {
            setIsSaving(true);
            setError(null);
            setSaveMessage(null);

            // Create the settings data object with all fields
            // The service will handle distinguishing between new and existing fields
            const settingsData: CustomFieldSettingsData = {
                systemFields,
                fixedFields,
                instituteFields,
                customFields, // Send all custom fields (including temp ones)
                fieldGroups,
                lastUpdated: new Date().toISOString(),
                version: 1,
            };

            const result = await saveCustomFieldSettings(settingsData);

            if (result.success) {
                setSaveMessage('Settings saved successfully!');
                // Clear the message after 3 seconds
                setTimeout(() => setSaveMessage(null), 3000);
            }
        } catch (err) {
            console.error('Error saving custom field settings:', err);
            setError('Failed to save settings. Please try again.');
            // Clear the error after 5 seconds
            setTimeout(() => setError(null), 5000);
        } finally {
            setIsSaving(false);
        }
    };

    const handleFieldSelection = (fieldId: string) => {
        setSelectedFields((prev) => {
            const newSet = new Set(prev);
            if (newSet.has(fieldId)) {
                newSet.delete(fieldId);
            } else {
                newSet.add(fieldId);
            }
            return newSet;
        });
    };

    const handleCreateGroup = () => {
        if (selectedFields.size === 0) return;

        // Collect all selected fields and convert them to group fields
        const selectedGroupFields: GroupField[] = [];

        // Check institute fields
        instituteFields.forEach((field) => {
            if (selectedFields.has(field.id)) {
                selectedGroupFields.push({
                    ...field,
                    groupInternalOrder: selectedGroupFields.length,
                });
            }
        });

        // Check custom fields
        customFields.forEach((field) => {
            if (selectedFields.has(field.id)) {
                selectedGroupFields.push({
                    ...field,
                    groupInternalOrder: selectedGroupFields.length,
                });
            }
        });

        // Check fixed fields
        fixedFields.forEach((field) => {
            if (selectedFields.has(field.id)) {
                // Convert FixedField to GroupField format
                selectedGroupFields.push({
                    id: field.id,
                    name: field.name,
                    type: 'text', // Fixed fields are typically text fields
                    required: field.required,
                    visibility: field.visibility,
                    order: field.order,
                    groupInternalOrder: selectedGroupFields.length,
                    canBeDeleted: field.canBeDeleted,
                    canBeEdited: field.canBeEdited,
                    canBeRenamed: field.canBeRenamed,
                    groupName: field.groupName || null,
                });
            }
        });

        // Check if any selected items are groups (nested groups)
        fieldGroups.forEach((group) => {
            if (selectedFields.has(group.id)) {
                // Add all fields from the selected group
                group.fields.forEach((field) => {
                    selectedGroupFields.push({
                        ...field,
                        groupInternalOrder: selectedGroupFields.length,
                    });
                });
            }
        });

        setNewGroup({
            name: '',
            fields: selectedGroupFields,
        });
        setShowGroupModal(true);
    };

    const handleAddGroup = () => {
        if (newGroup.name && newGroup.fields && newGroup.fields.length > 0) {
            const groupName = newGroup.name;
            // Create a new group with proper structure and add groupName to each field
            const groupWithId: FieldGroup = {
                id: `temp_group_${Date.now()}_${Math.random().toString(36).substr(2, 9)}`,
                name: groupName,
                fields: newGroup.fields.map((field, index) => {
                    // Add or append group name to the field
                    const existingGroupName = field.groupName;
                    const updatedGroupName = existingGroupName
                        ? `${existingGroupName},${groupName}`
                        : groupName;

                    return {
                        ...field,
                        groupInternalOrder: index,
                        groupName: updatedGroupName,
                    };
                }),
                order: fieldGroups.length, // Position at the end
            };

            // Update groupName for selected fields in their original locations (keep them as individuals)
            // Update institute fields
            setInstituteFields((prev) =>
                prev.map((field) => {
                    if (selectedFields.has(field.id)) {
                        const existingGroupName = field.groupName;
                        const updatedGroupName = existingGroupName
                            ? `${existingGroupName},${groupName}`
                            : groupName;
                        return { ...field, groupName: updatedGroupName };
                    }
                    return field;
                })
            );

            // Update custom fields
            setCustomFields((prev) =>
                prev.map((field) => {
                    if (selectedFields.has(field.id)) {
                        const existingGroupName = field.groupName;
                        const updatedGroupName = existingGroupName
                            ? `${existingGroupName},${groupName}`
                            : groupName;
                        return { ...field, groupName: updatedGroupName };
                    }
                    return field;
                })
            );

            // Update fixed fields
            setFixedFields((prev) =>
                prev.map((field) => {
                    if (selectedFields.has(field.id)) {
                        const existingGroupName = field.groupName;
                        const updatedGroupName = existingGroupName
                            ? `${existingGroupName},${groupName}`
                            : groupName;
                        return { ...field, groupName: updatedGroupName };
                    }
                    return field;
                })
            );

            // Handle nested groups: if a group is selected, add all its fields to the new group
            fieldGroups.forEach((group) => {
                if (selectedFields.has(group.id)) {
                    // Update groupName for fields in the selected group
                    setFieldGroups((prev) =>
                        prev.map((g) => {
                            if (g.id === group.id) {
                                return {
                                    ...g,
                                    fields: g.fields.map((field) => {
                                        const existingGroupName = field.groupName;
                                        const updatedGroupName = existingGroupName
                                            ? `${existingGroupName},${groupName}`
                                            : groupName;
                                        return { ...field, groupName: updatedGroupName };
                                    }),
                                };
                            }
                            return g;
                        })
                    );
                }
            });

            // Add the new group to field groups (keep existing groups)
            setFieldGroups((prev) => [...prev, groupWithId]);

            // Reset state
            setNewGroup({ name: '', fields: [] });
            setShowGroupModal(false);
            setSelectedFields(new Set());
        }
    };

    const handleAddFieldToGroup = (groupId: string) => {
        if (newField.name && newField.type) {
            const field = createTempCustomField(
                newField.name,
                newField.type,
                newField.type === 'dropdown' || newField.type === 'radio' || newField.type === 'multi_select' ? newField.options : undefined,
                newField.defaultValue,
                newField.fieldConfig
            );

            // Set visibility and required status
            field.visibility = newField.visibility!;
            field.required = newField.required || false;

            // Find the group to get its name
            const targetGroup = fieldGroups.find((g) => g.id === groupId);
            if (!targetGroup) return;

            // Add the field to the group
            setFieldGroups((prev) =>
                prev.map((group) => {
                    if (group.id === groupId) {
                        // Add or append group name to the field
                        const existingGroupName = field.groupName;
                        const updatedGroupName = existingGroupName
                            ? `${existingGroupName},${group.name}`
                            : group.name;

                        // Convert to GroupField by adding groupInternalOrder and groupName
                        const groupField: GroupField = {
                            ...field,
                            groupInternalOrder: group.fields.length,
                            groupName: updatedGroupName,
                        };

                        return {
                            ...group,
                            fields: [...group.fields, groupField],
                        };
                    }
                    return group;
                })
            );

            // Also add the field to custom fields list (as individual) with groupName
            const individualField: CustomField = {
                ...field,
                groupName: targetGroup.name,
            };
            setCustomFields((prev) => [...prev, individualField]);

            setNewField({
                name: '',
                type: 'text',
                options: [],
                defaultValue: '',
                fieldConfig: undefined,
                required: false,
                visibility: {
                    learnersList: false,
                    learnerEnrollment: false,
                    learnerProfile: false,
                },
            });
        }
    };

    const handleRemoveGroup = (groupId: string) => {
        // Find the group being removed
        const targetGroup = fieldGroups.find((g) => g.id === groupId);
        if (!targetGroup) return;

        // Remove the group from fieldGroups
        setFieldGroups((prev) => prev.filter((group) => group.id !== groupId));

        // Update groupName for all fields that were in this group (remove this group's name)
        const updateGroupName = (groupName: string | null | undefined): string | null => {
            if (groupName) {
                const groupNames = groupName
                    .split(',')
                    .filter((name) => name.trim() !== targetGroup.name.trim());
                return groupNames.length > 0 ? groupNames.join(',') : null;
            }
            return null;
        };

        // Update institute fields
        setInstituteFields((prev) =>
            prev.map((field) => ({
                ...field,
                groupName: updateGroupName(field.groupName),
            }))
        );

        // Update custom fields
        setCustomFields((prev) =>
            prev.map((field) => ({
                ...field,
                groupName: updateGroupName(field.groupName),
            }))
        );

        // Update fixed fields
        setFixedFields((prev) =>
            prev.map((field) => ({
                ...field,
                groupName: updateGroupName(field.groupName),
            }))
        );

        // Update fields in other groups
        setFieldGroups((prev) =>
            prev.map((group) => ({
                ...group,
                fields: group.fields.map((field) => ({
                    ...field,
                    groupName: updateGroupName(field.groupName),
                })),
            }))
        );
    };

    const handleRemoveFieldFromGroup = (groupId: string, fieldId: string) => {
        // Find the group and field being removed
        const targetGroup = fieldGroups.find((g) => g.id === groupId);
        if (!targetGroup) return;

        const removedField = targetGroup.fields.find((field) => field.id === fieldId);
        if (!removedField) return;

        // Remove field from the group
        setFieldGroups((prev) =>
            prev.map((group) => {
                if (group.id === groupId) {
                    return {
                        ...group,
                        fields: group.fields.filter((field) => field.id !== fieldId),
                    };
                }
                return group;
            })
        );

        // Update the field's groupName in all individual field lists
        if (removedField.groupName) {
            // Remove this group's name from the field's groupName
            const groupNames = removedField.groupName
                .split(',')
                .filter((name) => name.trim() !== targetGroup.name.trim());
            const updatedGroupName = groupNames.length > 0 ? groupNames.join(',') : null;

            // Update in institute fields
            setInstituteFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId ? { ...field, groupName: updatedGroupName } : field
                )
            );

            // Update in custom fields
            setCustomFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId ? { ...field, groupName: updatedGroupName } : field
                )
            );

            // Update in fixed fields
            setFixedFields((prev) =>
                prev.map((field) =>
                    field.id === fieldId ? { ...field, groupName: updatedGroupName } : field
                )
            );

            // Update in other groups where this field might exist
            setFieldGroups((prev) =>
                prev.map((group) => ({
                    ...group,
                    fields: group.fields.map((field) =>
                        field.id === fieldId ? { ...field, groupName: updatedGroupName } : field
                    ),
                }))
            );
        }
    };

    const VisibilityToggle: React.FC<{
        checked: boolean;
        onChange: () => void;
        label: string;
    }> = ({ checked, onChange, label }) => (
        <Button
            variant={checked ? 'secondary' : 'outline'}
            size="sm"
            onClick={onChange}
            className={`flex items-center gap-2 ${
                checked
                    ? 'bg-primary-50 text-primary-700 hover:bg-primary-100'
                    : 'bg-gray-100 text-gray-600 hover:bg-gray-200'
            }`}
            title={label}
        >
            {checked ? <Eye className="size-4" /> : <EyeSlash className="size-4" />}
            <span className="hidden lg:inline">{label}</span>
        </Button>
    );

    const DropdownOptionsManager: React.FC<{ field: CustomField }> = ({ field }) => {
        const [editingOptionIndex, setEditingOptionIndex] = useState<number | null>(null);
        const [editingValue, setEditingValue] = useState('');
        const [newOptionValue, setNewOptionValue] = useState('');

        const startEditing = (index: number, value: string) => {
            setEditingOptionIndex(index);
            setEditingValue(value);
        };

        const saveEdit = () => {
            if (editingOptionIndex !== null && editingValue.trim()) {
                handleEditOption(field.id, editingOptionIndex, editingValue.trim());
                setEditingOptionIndex(null);
                setEditingValue('');
            }
        };

        const cancelEdit = () => {
            setEditingOptionIndex(null);
            setEditingValue('');
        };

        const handleAddOptionForField = () => {
            if (newOptionValue.trim()) {
                handleAddOption(field.id, newOptionValue);
                setNewOptionValue('');
            }
        };

        return (
            <div className="mt-3 border-t border-neutral-100 pt-3">
                <h4 className="mb-1 flex items-baseline gap-2 text-body font-semibold text-neutral-900">
                    Options
                    <span className="text-caption font-medium tabular-nums text-neutral-500">
                        {field.options?.length || 0}
                    </span>
                </h4>
                {field.options && field.options.length > 0 ? (
                    <ol className="divide-y divide-neutral-100">
                        {field.options.map((option, index) => (
                            <li key={index} className="flex items-center gap-2 py-1.5">
                                <span className="w-5 shrink-0 text-body font-medium tabular-nums text-neutral-500">
                                    {index + 1}
                                </span>
                                {editingOptionIndex === index ? (
                                    <>
                                        <Input
                                            type="text"
                                            value={editingValue}
                                            onChange={(e) => setEditingValue(e.target.value)}
                                            className="flex-1"
                                            onKeyDown={(e) => {
                                                if (e.key === 'Enter') saveEdit();
                                                if (e.key === 'Escape') cancelEdit();
                                            }}
                                            autoFocus
                                        />
                                        <MyButton scale="small" onClick={saveEdit}>
                                            Save
                                        </MyButton>
                                        <MyButton
                                            scale="small"
                                            buttonType="secondary"
                                            onClick={cancelEdit}
                                        >
                                            Cancel
                                        </MyButton>
                                    </>
                                ) : (
                                    <>
                                        <span className="min-w-0 flex-1 truncate text-body text-neutral-900">
                                            {option}
                                        </span>
                                        <Button
                                            onClick={() => startEditing(index, option)}
                                            size="sm"
                                            variant="ghost"
                                            className="size-8 p-0"
                                            title="Edit option"
                                        >
                                            <PencilSimple className="size-4" />
                                        </Button>
                                        <Button
                                            onClick={() => handleRemoveOption(field.id, index)}
                                            size="sm"
                                            variant="ghost"
                                            className="size-8 p-0 hover:bg-danger-50 hover:text-danger-600"
                                            title="Delete option"
                                        >
                                            <Trash className="size-4" />
                                        </Button>
                                    </>
                                )}
                            </li>
                        ))}
                    </ol>
                ) : (
                    <p className="py-1 text-body text-neutral-600">
                        No options yet. Add the first one below.
                    </p>
                )}
                <div className="mt-2 flex items-center gap-2">
                    <Input
                        type="text"
                        value={newOptionValue}
                        onChange={(e) => setNewOptionValue(e.target.value)}
                        placeholder="Type an option and press Enter"
                        className="flex-1"
                        onKeyDown={(e) => {
                            if (e.key === 'Enter') handleAddOptionForField();
                        }}
                    />
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={handleAddOptionForField}
                        disable={!newOptionValue.trim()}
                    >
                        <Plus size={16} />
                        Add
                    </MyButton>
                </div>
            </div>
        );
    };

    return (
        <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={handleDragEnd}>
            <div className="space-y-6">
                <PageHeader
                    title="Custom Fields Settings"
                    description="Configure how fields appear across different parts of the system."
                    actions={
                        <>
                            <MyButton
                                onClick={handleCreateGroup}
                                disabled={selectedFields.size === 0}
                                buttonType="secondary"
                                scale="medium"
                            >
                                <FolderPlus className="size-4" />
                                Add Group
                            </MyButton>
                            <MyButton
                                onClick={() => setShowAddModal(true)}
                                buttonType="secondary"
                                scale="medium"
                            >
                                <Plus className="size-4" />
                                Add Custom Field
                            </MyButton>
                            <MyButton onClick={handleSaveChanges} scale="medium" disable={isSaving}>
                                {isSaving && <CircleNotch className="size-4 animate-spin" />}
                                {isSaving ? 'Saving...' : 'Save'}
                            </MyButton>
                        </>
                    }
                />

                {/* Success/Error Messages */}
                {saveMessage && (
                    <div className="flex items-center gap-2 rounded-lg border border-success-200 bg-success-50 p-3 text-success-700">
                        <CheckCircle className="size-4" />
                        {saveMessage}
                    </div>
                )}

                {error && (
                    <div className="flex items-center gap-2 rounded-lg border border-danger-200 bg-danger-50 p-3 text-danger-700">
                        <WarningCircle className="size-4" />
                        {error}
                    </div>
                )}

                {/* Loading State - Commented out for now */}
                {/* {isLoading && (
                    <div className="flex items-center justify-center py-12">
                        <div className="flex items-center gap-3 text-gray-600">
                            <Loader2 className="size-6 animate-spin" />
                            <span>Loading custom field settings...</span>
                        </div>
                    </div>
                )} */}

                {/* System Fields Section - Only show when not loading */}
                {!isLoading && (
                    <SectionCard
                        title="System Fields"
                        description="Customize the display names, order and visibility of system fields."
                        flush
                        bodyClassName="space-y-4"
                    >
                            <Table flush>
                                    <TableHeader>
                                        <TableRow>
                                            <TableHead className="text-center"></TableHead>
                                            <TableHead>
                                                Default Name
                                            </TableHead>
                                            <TableHead>
                                                Display Name
                                            </TableHead>
                                            <TableHead className="text-center">
                                                Order
                                            </TableHead>
                                            <TableHead className="text-center">
                                                Visibility
                                            </TableHead>
                                        </TableRow>
                                    </TableHeader>
                                    <TableBody>
                                        <SortableContext
                                            items={systemFields.map((field) => field.key)}
                                            strategy={verticalListSortingStrategy}
                                        >
                                            {systemFields.map((field, index) => (
                                                <SortableTableRow
                                                    key={field.key}
                                                    id={field.key}
                                                    disabled={false}
                                                >
                                                    <TableCell>
                                                        <div className="flex items-center gap-2">
                                                            <span className="text-sm font-medium text-gray-700">
                                                                {getSystemFieldDefaultLabel(
                                                                    field.key,
                                                                    field.defaultValue
                                                                )}
                                                            </span>
                                                        </div>
                                                    </TableCell>
                                                    <TableCell>
                                                        <Input
                                                            type="text"
                                                            value={field.customValue}
                                                            onChange={(e) =>
                                                                handleSystemFieldNameChange(
                                                                    field.key,
                                                                    e.target.value
                                                                )
                                                            }
                                                            placeholder={getSystemFieldDefaultLabel(
                                                                field.key,
                                                                field.defaultValue
                                                            )}
                                                            className="max-w-md"
                                                        />
                                                    </TableCell>
                                                    <TableCell className="text-center text-neutral-600">
                                                        {index + 1}
                                                    </TableCell>
                                                    <TableCell className="text-center">
                                                        <Switch
                                                            aria-label={getSystemFieldDefaultLabel(field.key, field.defaultValue)}
                                                            checked={field.visibility}
                                                            onCheckedChange={() =>
                                                                handleSystemFieldVisibilityToggle(
                                                                    field.key
                                                                )
                                                            }
                                                        />
                                                    </TableCell>
                                                </SortableTableRow>
                                            ))}
                                        </SortableContext>
                                    </TableBody>
                                </Table>

                            {systemFields.length === 0 && (
                                <EmptyState
                                    compact
                                    title="No system fields configured"
                                    description="System fields will be loaded from your settings"
                                />
                            )}
                        </SectionCard>
                )}

                {/* Institute Fields Section - Only show when not loading */}
                {!isLoading && (
                    <Card className="shadow-sm">
                        <CardHeader>
                            <CardTitle className="flex items-center gap-2 text-xl">
                                Institute Fields
                            </CardTitle>
                            <p className="mt-2 text-sm text-gray-600">
                                Select fields and groups using the checkboxes on the left to create
                                groups. All fields are part of institute fields. You can create
                                nested groups by selecting existing groups. Use the &quot;Add
                                Group&quot; button to combine selected items.
                            </p>
                            <NameSplitToggle onChanged={loadSettings} />
                        </CardHeader>

                        <CardContent className="space-y-6">
                            <SortableContext
                                items={getAllItemIds()}
                                strategy={verticalListSortingStrategy}
                            >
                                {/* All Institute Fields */}
                                <div className="space-y-4">
                                    {/* System Fields Table */}
                                    <Table flush>
                                            <TableHeader>
                                                <TableRow>
                                                    <TableHead className="text-center"></TableHead>
                                                    <TableHead className="text-center">
                                                        Select
                                                    </TableHead>
                                                    <TableHead>
                                                        Field Name
                                                    </TableHead>
                                                    <TableHead className="text-center">
                                                        Required
                                                    </TableHead>
                                                    <TableHead className="text-center">
                                                        Delete
                                                    </TableHead>
                                                    {visibilityLabels.map(
                                                        ({ key, label, icon: Icon }) => (
                                                            <TableHead
                                                                key={key}
                                                                className="text-center"
                                                            >
                                                                <div className="flex flex-col items-center gap-1">
                                                                    <Icon className="size-4 text-gray-500" />
                                                                    <span className="text-xs">
                                                                        {label}
                                                                    </span>
                                                                </div>
                                                            </TableHead>
                                                        )
                                                    )}
                                                </TableRow>
                                            </TableHeader>
                                            <TableBody>
                                                {fixedFields.map((field) => (
                                                    <SortableTableRow
                                                        key={field.id}
                                                        id={field.id}
                                                        disabled={false}
                                                    >
                                                        <TableCell className="text-center">
                                                            <Checkbox aria-label={actionName('selectRow')}
                                                                checked={selectedFields.has(
                                                                    field.id
                                                                )}
                                                                onCheckedChange={() =>
                                                                    handleFieldSelection(field.id)
                                                                }
                                                            />
                                                        </TableCell>
                                                        <TableCell>
                                                            <div className="flex items-center gap-2">
                                                                <div className="relative">
                                                                    <span className="font-medium text-gray-900">
                                                                        {field.name}
                                                                    </span>
                                                                    {field.required && (
                                                                        <span className="ms-0.5 text-danger-600">*</span>
                                                                    )}
                                                                </div>
                                                                <span
                                                                    className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                                                    title="Locked default field — created automatically when the institute was provisioned. Cannot be deleted, but its visibility and required state can be changed."
                                                                >
                                                                    DEFAULT
                                                                </span>
                                                            </div>
                                                        </TableCell>
                                                        <TableCell className="text-center">
                                                            <Switch
                                                                aria-label={`Required: ${field.name}`}
                                                                checked={field.required}
                                                                onCheckedChange={() =>
                                                                    handleFixedFieldRequiredChange(
                                                                        field.id
                                                                    )
                                                                }
                                                            />
                                                        </TableCell>
                                                        <TableCell className="text-center">
                                                            <Button
                                                                onClick={() =>
                                                                    openDeleteDialog(field.id, field.name)
                                                                }
                                                                variant="ghost"
                                                                size="sm"
                                                                className="text-danger-500 hover:bg-danger-50 hover:text-danger-600"
                                                                title="Delete field — opens a dialog showing every place this field is used"
                                                            >
                                                                <Trash className="size-4" />
                                                            </Button>
                                                        </TableCell>
                                                        {visibilityLabels.map(({ key, label }) => (
                                                            <TableCell
                                                                key={key}
                                                                className="text-center"
                                                            >
                                                                <VisibilityToggle
                                                                    checked={
                                                                        field.visibility[
                                                                            key as keyof FieldVisibility
                                                                        ]
                                                                    }
                                                                    onChange={() =>
                                                                        handleFixedFieldVisibilityChange(
                                                                            field.id,
                                                                            key as keyof FieldVisibility
                                                                        )
                                                                    }
                                                                    label={label}
                                                                />
                                                            </TableCell>
                                                        ))}
                                                    </SortableTableRow>
                                                ))}
                                            </TableBody>
                                        </Table>

                                    {/* Editable Institute Fields */}
                                    {instituteFields.map((field) => (
                                        <SortableItem key={field.id} id={field.id}>
                                            <div className="rounded-lg border border-gray-200 p-4 hover:bg-gray-50">
                                                {/* Field Name and Delete Button Row */}
                                                <div className="mb-4 flex items-center justify-between">
                                                    <div className="flex items-center gap-4">
                                                        <Checkbox aria-label={actionName('selectRow')}
                                                            checked={selectedFields.has(field.id)}
                                                            onCheckedChange={() =>
                                                                handleFieldSelection(field.id)
                                                            }
                                                        />
                                                        <div className="w-48">
                                                            <div className="relative">
                                                                <Input
                                                                    type="text"
                                                                    value={field.name}
                                                                    onChange={(e) =>
                                                                        handleInstituteFieldNameChange(
                                                                            field.id,
                                                                            e.target.value
                                                                        )
                                                                    }
                                                                    className="w-full pr-8"
                                                                    placeholder="Field name"
                                                                />
                                                                {field.required && (
                                                                    <span className="ms-0.5 text-danger-600">*</span>
                                                                )}
                                                            </div>
                                                        </div>
                                                        <div className="w-48">
                                                            <Select
                                                                value={field.type}
                                                                onValueChange={(value) =>
                                                                    handleInstituteFieldTypeChange(
                                                                        field.id,
                                                                        value as CustomFieldType
                                                                    )
                                                                }
                                                            >
                                                                <SelectTrigger className="w-full">
                                                                    <SelectValue />
                                                                </SelectTrigger>
                                                                <SelectContent>
                                                                    {CUSTOM_FIELD_TYPES.map((ft) => (
                                                                        <SelectItem key={ft.value} value={ft.value}>
                                                                            {ft.label}
                                                                        </SelectItem>
                                                                    ))}
                                                                </SelectContent>
                                                            </Select>
                                                        </div>
                                                        <div className="flex items-center gap-2">
                                                            <span className="text-sm font-medium text-gray-700">
                                                                Required:
                                                            </span>
                                                            <Switch aria-label="Required:"
                                                                checked={field.required}
                                                                onCheckedChange={() =>
                                                                    handleInstituteFieldRequiredChange(
                                                                        field.id
                                                                    )
                                                                }
                                                            />
                                                        </div>
                                                    </div>
                                                    <Button
                                                        onClick={() =>
                                                            openDeleteDialog(field.id, field.name)
                                                        }
                                                        variant="destructive"
                                                        size="sm"
                                                        className="bg-danger-500 px-3 py-2 text-white hover:bg-danger-600"
                                                        title="Delete field — opens a dialog showing every place this field is used"
                                                    >
                                                        <Trash className="size-4" />
                                                    </Button>
                                                </div>

                                                {/* Usage Information */}
                                                <div className="mb-3 ml-8 flex items-center gap-3">
                                                    {field.canBeEdited !== false && (
                                                        <Badge
                                                            variant="outline"
                                                            className="border-primary-200 bg-primary-50 text-2xs font-medium text-primary-700 hover:bg-primary-50"
                                                            title="Institute-wide default field. Available for selection in every Enroll Invite, Audience, Live Class and Assessment create dialog."
                                                        >
                                                            DEFAULT
                                                        </Badge>
                                                    )}
                                                    {field.canBeEdited === false && (
                                                        <Badge
                                                            variant="outline"
                                                            className="border-gray-200 bg-gray-50 text-2xs font-medium text-gray-600 hover:bg-gray-100"
                                                            title="Feature-scoped field — created from an Invite, Live Session, or Assessment dialog. Not a default."
                                                        >
                                                            FEATURE
                                                        </Badge>
                                                    )}
                                                    {field.usage && (
                                                        <>
                                                            <div className="flex flex-wrap items-center gap-3 text-xs text-gray-500">
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in invite lists"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Invites:
                                                                    </span>
                                                                    {field.usage.enrollInviteCount}
                                                                </span>
                                                                <span className="h-3 w-px bg-gray-300" />
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in audience campaigns"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Audience:
                                                                    </span>
                                                                    {field.usage.audienceCount}
                                                                </span>
                                                                <span className="h-3 w-px bg-gray-300" />
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in live sessions"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Sessions:
                                                                    </span>
                                                                    {field.usage.sessionCount ?? 0}
                                                                </span>
                                                                <span className="h-3 w-px bg-gray-300" />
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in assessments"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Assessments:
                                                                    </span>
                                                                    {field.usage.assessmentCount ?? 0}
                                                                </span>
                                                            </div>
                                                            {field.usage.isDefault && (
                                                                <Badge
                                                                    variant="secondary"
                                                                    className="bg-gray-100 text-2xs text-gray-600 hover:bg-gray-200"
                                                                >
                                                                    Default
                                                                </Badge>
                                                            )}
                                                        </>
                                                    )}
                                                </div>

                                                {/* Visibility Controls */}
                                                <div className="mb-3">
                                                    <div className="flex flex-wrap gap-2">
                                                        {visibilityLabels.map(({ key, label }) => (
                                                            <VisibilityToggle
                                                                key={key}
                                                                checked={
                                                                    field.visibility[
                                                                        key as keyof FieldVisibility
                                                                    ]
                                                                }
                                                                onChange={() =>
                                                                    handleInstituteFieldVisibilityChange(
                                                                        field.id,
                                                                        key as keyof FieldVisibility
                                                                    )
                                                                }
                                                                label={label}
                                                            />
                                                        ))}
                                                    </div>
                                                </div>

                                                {/* Dropdown / Radio Options Manager */}
                                                {(field.type === 'dropdown' || field.type === 'radio' || field.type === 'multi_select') && (
                                                    <DropdownOptionsManager field={field} />
                                                )}
                                            </div>
                                        </SortableItem>
                                    ))}

                                    {/* Custom Fields */}
                                    {customFields.map((field) => (
                                        <SortableItem key={field.id} id={field.id}>
                                            <div className="rounded-lg border border-gray-200 p-4 hover:bg-gray-50">
                                                {/* Field Name and Delete Button Row */}
                                                <div className="mb-4 flex items-center justify-between">
                                                    <div className="flex items-center gap-4">
                                                        <Checkbox aria-label={actionName('selectRow')}
                                                            checked={selectedFields.has(field.id)}
                                                            onCheckedChange={() =>
                                                                handleFieldSelection(field.id)
                                                            }
                                                        />
                                                        <div className="w-48">
                                                            <div className="relative">
                                                                <Input
                                                                    type="text"
                                                                    value={field.name}
                                                                    onChange={(e) =>
                                                                        handleCustomFieldNameChange(
                                                                            field.id,
                                                                            e.target.value
                                                                        )
                                                                    }
                                                                    className="w-full pr-8"
                                                                    placeholder="Field name"
                                                                />
                                                                {field.required && (
                                                                    <span className="ms-0.5 text-danger-600">*</span>
                                                                )}
                                                            </div>
                                                        </div>
                                                        <div className="w-48">
                                                            <Select
                                                                value={field.type}
                                                                onValueChange={(value) =>
                                                                    handleCustomFieldTypeChange(
                                                                        field.id,
                                                                        value as CustomFieldType
                                                                    )
                                                                }
                                                            >
                                                                <SelectTrigger className="w-full">
                                                                    <SelectValue />
                                                                </SelectTrigger>
                                                                <SelectContent>
                                                                    {CUSTOM_FIELD_TYPES.map((ft) => (
                                                                        <SelectItem key={ft.value} value={ft.value}>
                                                                            {ft.label}
                                                                        </SelectItem>
                                                                    ))}
                                                                </SelectContent>
                                                            </Select>
                                                        </div>
                                                        <div className="flex items-center gap-2">
                                                            <span className="text-sm font-medium text-gray-700">
                                                                Required:
                                                            </span>
                                                            <Switch aria-label="Required:"
                                                                checked={field.required}
                                                                onCheckedChange={() =>
                                                                    handleCustomFieldRequiredChange(
                                                                        field.id
                                                                    )
                                                                }
                                                            />
                                                        </div>
                                                    </div>
                                                    <Button
                                                        onClick={() =>
                                                            openDeleteDialog(field.id, field.name)
                                                        }
                                                        variant="destructive"
                                                        size="sm"
                                                        className="bg-danger-500 px-3 py-2 text-white hover:bg-danger-600"
                                                        title="Delete field — opens a dialog showing every place this field is used"
                                                    >
                                                        <Trash className="size-4" />
                                                    </Button>
                                                </div>

                                                {/* Usage Information */}
                                                <div className="mb-3 ml-8 flex items-center gap-3">
                                                    {field.canBeEdited !== false && (
                                                        <Badge
                                                            variant="outline"
                                                            className="border-primary-200 bg-primary-50 text-2xs font-medium text-primary-700 hover:bg-primary-50"
                                                            title="Institute-wide default field. Available for selection in every Enroll Invite, Audience, Live Class and Assessment create dialog."
                                                        >
                                                            DEFAULT
                                                        </Badge>
                                                    )}
                                                    {field.canBeEdited === false && (
                                                        <Badge
                                                            variant="outline"
                                                            className="border-gray-200 bg-gray-50 text-2xs font-medium text-gray-600 hover:bg-gray-100"
                                                            title="Feature-scoped field — created from an Invite, Live Session, or Assessment dialog. Not a default."
                                                        >
                                                            FEATURE
                                                        </Badge>
                                                    )}
                                                    {field.usage && (
                                                        <>
                                                            <div className="flex flex-wrap items-center gap-3 text-xs text-gray-500">
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in invite lists"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Invites:
                                                                    </span>
                                                                    {field.usage.enrollInviteCount}
                                                                </span>
                                                                <span className="h-3 w-px bg-gray-300" />
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in audience campaigns"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Audience:
                                                                    </span>
                                                                    {field.usage.audienceCount}
                                                                </span>
                                                                <span className="h-3 w-px bg-gray-300" />
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in live sessions"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Sessions:
                                                                    </span>
                                                                    {field.usage.sessionCount ?? 0}
                                                                </span>
                                                                <span className="h-3 w-px bg-gray-300" />
                                                                <span
                                                                    className="flex items-center gap-1.5"
                                                                    title="Number of times used in assessments"
                                                                >
                                                                    <span className="font-medium text-gray-700">
                                                                        Assessments:
                                                                    </span>
                                                                    {field.usage.assessmentCount ?? 0}
                                                                </span>
                                                            </div>
                                                            {field.usage.isDefault && (
                                                                <Badge
                                                                    variant="secondary"
                                                                    className="bg-gray-100 text-2xs text-gray-600 hover:bg-gray-200"
                                                                >
                                                                    Default
                                                                </Badge>
                                                            )}
                                                        </>
                                                    )}
                                                </div>

                                                {/* Visibility Controls */}
                                                <div className="mb-3">
                                                    <div className="flex flex-wrap gap-2">
                                                        {visibilityLabels.map(({ key, label }) => (
                                                            <VisibilityToggle
                                                                key={key}
                                                                checked={
                                                                    field.visibility[
                                                                        key as keyof FieldVisibility
                                                                    ]
                                                                }
                                                                onChange={() =>
                                                                    handleCustomFieldVisibilityChange(
                                                                        field.id,
                                                                        key as keyof FieldVisibility
                                                                    )
                                                                }
                                                                label={label}
                                                            />
                                                        ))}
                                                    </div>
                                                </div>

                                                {/* Dropdown / Radio Options Manager */}
                                                {(field.type === 'dropdown' || field.type === 'radio' || field.type === 'multi_select') && (
                                                    <DropdownOptionsManager field={field} />
                                                )}
                                            </div>
                                        </SortableItem>
                                    ))}

                                    {/* Field Groups */}
                                    {fieldGroups.map((group) => (
                                        <SortableItem key={group.id} id={group.id}>
                                            <div className="rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                                                <div className="mb-4 flex items-center justify-between">
                                                    <div className="flex items-center gap-4">
                                                        <Checkbox aria-label={group.name}
                                                            checked={selectedFields.has(group.id)}
                                                            onCheckedChange={() =>
                                                                handleFieldSelection(group.id)
                                                            }
                                                        />
                                                        <h3 className="text-title text-neutral-900">
                                                            {group.name}
                                                        </h3>
                                                    </div>
                                                    <Button
                                                        onClick={() => handleRemoveGroup(group.id)}
                                                        variant="destructive"
                                                        size="sm"
                                                        className="bg-danger-500 px-3 py-2 text-white hover:bg-danger-600"
                                                        title="Delete group"
                                                    >
                                                        <Trash className="size-4" />
                                                    </Button>
                                                </div>

                                                <SortableContext
                                                    items={group.fields.map((field) => field.id)}
                                                    strategy={verticalListSortingStrategy}
                                                >
                                                    <div className="space-y-3">
                                                        {/* All Fields and Groups */}
                                                        {group.fields.map((field) => (
                                                            <SortableItem
                                                                key={field.id}
                                                                id={field.id}
                                                            >
                                                                <div className="flex items-center justify-between rounded-lg border border-neutral-200 bg-white p-3">
                                                                    <div className="flex items-center gap-4">
                                                                        <div className="relative">
                                                                            <span className="font-medium text-gray-900">
                                                                                {field.name}
                                                                            </span>
                                                                            {'required' in field &&
                                                                                field.required && (
                                                                                    <span className="ms-0.5 text-danger-600">*</span>
                                                                                )}
                                                                        </div>
                                                                        <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                                                            {'type' in field
                                                                                ? field.type
                                                                                : 'System Field'}
                                                                        </span>
                                                                        {'type' in field &&
                                                                            field.type ===
                                                                                'dropdown' &&
                                                                            field.options && (
                                                                                <span className="text-sm text-gray-600">
                                                                                    {
                                                                                        field
                                                                                            .options
                                                                                            .length
                                                                                    }{' '}
                                                                                    options
                                                                                </span>
                                                                            )}
                                                                    </div>
                                                                    <Button
                                                                        onClick={() =>
                                                                            handleRemoveFieldFromGroup(
                                                                                group.id,
                                                                                field.id
                                                                            )
                                                                        }
                                                                        variant="destructive"
                                                                        size="sm"
                                                                        className="bg-danger-400 px-2 py-1 text-xs text-white hover:bg-danger-500"
                                                                        title="Remove from group"
                                                                    >
                                                                        <X className="size-3" />
                                                                    </Button>
                                                                </div>
                                                            </SortableItem>
                                                        ))}
                                                    </div>
                                                </SortableContext>

                                                {/* Add Field to Group */}
                                                <div className="mt-4 border-t border-neutral-200 pt-4">
                                                    <h4 className="mb-3 text-body font-semibold text-neutral-900">
                                                        Add Field to Group
                                                    </h4>
                                                    <div className="flex items-center gap-3">
                                                        <div className="relative flex-1">
                                                            <Input
                                                                type="text"
                                                                value={newField.name}
                                                                onChange={(e) =>
                                                                    setNewField((prev) => ({
                                                                        ...prev,
                                                                        name: e.target.value,
                                                                    }))
                                                                }
                                                                className="w-full pr-8"
                                                                placeholder="Field name"
                                                            />
                                                            {newField.required && (
                                                                <span className="ms-0.5 text-danger-600">*</span>
                                                            )}
                                                        </div>
                                                        <Select
                                                            value={newField.type}
                                                            onValueChange={(value) =>
                                                                setNewField((prev) => ({
                                                                    ...prev,
                                                                    type: value as CustomFieldType,
                                                                    options:
                                                                        value === 'dropdown' || value === 'radio'
                                                                            ? ['Option 1']
                                                                            : undefined,
                                                                }))
                                                            }
                                                        >
                                                            <SelectTrigger className="w-48">
                                                                <SelectValue />
                                                            </SelectTrigger>
                                                            <SelectContent>
                                                                {CUSTOM_FIELD_TYPES.map((ft) => (
                                                                    <SelectItem key={ft.value} value={ft.value}>
                                                                        {ft.label}
                                                                    </SelectItem>
                                                                ))}
                                                            </SelectContent>
                                                        </Select>
                                                        <div className="flex items-center gap-2">
                                                            <span className="text-sm font-medium text-gray-700">
                                                                Required:
                                                            </span>
                                                            <Switch aria-label="Required:"
                                                                checked={newField.required || false}
                                                                onCheckedChange={(checked) =>
                                                                    setNewField((prev) => ({
                                                                        ...prev,
                                                                        required: checked,
                                                                    }))
                                                                }
                                                            />
                                                        </div>
                                                        <Button title={actionName('add')}
                                                            onClick={() =>
                                                                handleAddFieldToGroup(group.id)
                                                            }
                                                            disabled={!newField.name}
                                                            size="sm"
                                                            className="bg-primary-500 p-3 text-primary-foreground hover:bg-primary-solid-hover disabled:cursor-not-allowed disabled:opacity-50"
                                                        >
                                                            <Plus className="size-4" />
                                                        </Button>
                                                    </div>
                                                </div>
                                            </div>
                                        </SortableItem>
                                    ))}

                                    {/* Empty State */}
                                    {instituteFields.length === 0 &&
                                        customFields.length === 0 &&
                                        fieldGroups.length === 0 && (
                                            <EmptyState
                                                compact
                                                title="No institute fields available."
                                                description="Click Add Custom Field to get started."
                                            />
                                        )}
                                </div>
                            </SortableContext>
                        </CardContent>
                    </Card>
                )}

                {/* Create Field Group Dialog */}
                <Dialog open={showGroupModal} onOpenChange={setShowGroupModal}>
                    <DialogContent className="max-h-[90vh] min-w-fit overflow-y-auto">
                        <DialogHeader>
                            <DialogTitle>
                                Create Field Group
                            </DialogTitle>
                        </DialogHeader>

                        <div className="space-y-6 py-4">
                            {/* Group Name */}
                            <div className="space-y-2">
                                <Label
                                    htmlFor="groupName"
                                >
                                    Name
                                </Label>
                                <Input
                                    id="groupName"
                                    type="text"
                                    value={newGroup.name}
                                    onChange={(e) =>
                                        setNewGroup((prev) => ({
                                            ...prev,
                                            name: e.target.value,
                                        }))
                                    }
                                    placeholder="Enter name"
                                    className="w-full"
                                />
                            </div>

                            {/* Selected Items Preview */}
                            <div className="space-y-2">
                                <Label className="text-sm font-medium text-gray-700">
                                    Selected Items ({newGroup.fields?.length || 0})
                                </Label>
                                <div className="space-y-2">
                                    {newGroup.fields?.map((field) => (
                                        <Card key={field.id} className="bg-gray-50 p-3">
                                            <div className="flex items-center gap-4">
                                                <div className="relative">
                                                    <span className="font-medium text-gray-900">
                                                        {field.name}
                                                    </span>
                                                    {'required' in field && field.required && (
                                                        <span className="ms-0.5 text-danger-600">*</span>
                                                    )}
                                                </div>
                                                <Badge variant="secondary" className="text-xs">
                                                    {'type' in field ? field.type : 'System Field'}
                                                </Badge>
                                            </div>
                                        </Card>
                                    ))}
                                </div>
                            </div>

                            {/* Add Custom Field to Group */}
                            <div className="space-y-4">
                                <Label className="text-sm font-medium text-gray-700">
                                    Add Custom Field to Group only
                                </Label>
                                <div className="flex items-center gap-3">
                                    <div className="relative flex-1">
                                        <Input
                                            type="text"
                                            value={newField.name}
                                            onChange={(e) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    name: e.target.value,
                                                }))
                                            }
                                            placeholder="Field name"
                                            className="pr-8"
                                        />
                                        {newField.required && (
                                            <span className="ms-0.5 text-danger-600">*</span>
                                        )}
                                    </div>
                                    <Select
                                        value={newField.type}
                                        onValueChange={(value) =>
                                            setNewField((prev) => ({
                                                ...prev,
                                                type: value as CustomFieldType,
                                                options:
                                                    value === 'dropdown' || value === 'radio' ? ['Option 1'] : undefined,
                                            }))
                                        }
                                    >
                                        <SelectTrigger aria-label="Add Custom Field to Group only" className="w-48">
                                            <SelectValue />
                                        </SelectTrigger>
                                        <SelectContent>
                                            {CUSTOM_FIELD_TYPES.map((ft) => (
                                                <SelectItem key={ft.value} value={ft.value}>
                                                    {ft.label}
                                                </SelectItem>
                                            ))}
                                        </SelectContent>
                                    </Select>
                                    <div className="flex items-center gap-2">
                                        <Label className="text-sm font-medium text-gray-700">
                                            Required:
                                        </Label>
                                        <Switch aria-label="Required:"
                                            checked={newField.required || false}
                                            onCheckedChange={(checked) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    required: checked,
                                                }))
                                            }
                                        />
                                    </div>
                                    <Button title={actionName('add')}
                                        onClick={() => {
                                            if (newField.name && newField.type) {
                                                const field = createTempCustomField(
                                                    newField.name,
                                                    newField.type,
                                                    newField.type === 'dropdown' || newField.type === 'radio' || newField.type === 'multi_select'
                                                        ? newField.options
                                                        : undefined,
                                                    newField.defaultValue,
                                                    newField.fieldConfig
                                                );

                                                // Set visibility and required status
                                                field.visibility = newField.visibility!;
                                                field.required = newField.required || false;

                                                // Convert to GroupField format
                                                const groupField: GroupField = {
                                                    ...field,
                                                    groupInternalOrder: 0, // Will be updated
                                                };

                                                setNewGroup((prev) => ({
                                                    ...prev,
                                                    fields: [...(prev.fields || []), groupField],
                                                }));
                                                setNewField({
                                                    name: '',
                                                    type: 'text',
                                                    options: [],
                                                    defaultValue: '',
                                                    fieldConfig: undefined,
                                                    required: false,
                                                    visibility: {
                                                        learnersList: false,
                                                        learnerEnrollment: false,
                                                        learnerProfile: false,
                                                    },
                                                });
                                            }
                                        }}
                                        disabled={!newField.name}
                                        size="sm"
                                        className="bg-primary-500 text-primary-foreground"
                                    >
                                        <Plus className="size-4" />
                                    </Button>
                                </div>{' '}
                                {/* Initial Options for Dropdown / Radio */}
                                {(newField.type === 'dropdown' || newField.type === 'radio' || newField.type === 'multi_select') && (
                                    <div className="space-y-2">
                                        <Label className="text-sm font-medium text-gray-700">
                                            Initial Options
                                        </Label>
                                        <div className="space-y-2">
                                            {newField.options?.map((option, index) => (
                                                <div
                                                    key={index}
                                                    className="flex items-center gap-2"
                                                >
                                                    <Input
                                                        type="text"
                                                        value={option}
                                                        onChange={(e) =>
                                                            setNewField((prev) => ({
                                                                ...prev,
                                                                options: prev.options?.map(
                                                                    (opt, i) =>
                                                                        i === index
                                                                            ? e.target.value
                                                                            : opt
                                                                ),
                                                            }))
                                                        }
                                                        placeholder={`Option ${index + 1}`}
                                                        className="flex-1 text-sm"
                                                    />
                                                    <Button title={actionName('delete')}
                                                        onClick={() =>
                                                            setNewField((prev) => ({
                                                                ...prev,
                                                                options: prev.options?.filter(
                                                                    (_, i) => i !== index
                                                                ),
                                                            }))
                                                        }
                                                        variant="destructive"
                                                        size="sm"
                                                        className="px-2 py-1"
                                                    >
                                                        <Trash className="size-3" />
                                                    </Button>
                                                </div>
                                            ))}
                                            <Button
                                                onClick={() =>
                                                    setNewField((prev) => ({
                                                        ...prev,
                                                        options: [
                                                            ...(prev.options || []),
                                                            `Option ${(prev.options?.length || 0) + 1}`,
                                                        ],
                                                    }))
                                                }
                                                variant="outline"
                                                size="sm"
                                                className="flex items-center gap-2"
                                            >
                                                <Plus className="size-3" />
                                                Add Option
                                            </Button>
                                        </div>
                                    </div>
                                )}
                            </div>
                        </div>

                        <DialogFooter>
                            <Button onClick={() => setShowGroupModal(false)} variant="outline">
                                Cancel
                            </Button>
                            <MyButton
                                onClick={handleAddGroup}
                                disable={!newGroup.name || !newGroup.fields?.length}
                            >
                                Create Group
                            </MyButton>
                        </DialogFooter>
                    </DialogContent>
                </Dialog>

                {/* Add Custom Field Dialog */}
                <Dialog open={showAddModal} onOpenChange={setShowAddModal}>
                    <DialogContent className="max-h-[90vh] min-w-fit overflow-y-auto">
                        <DialogHeader>
                            <DialogTitle>
                                Add Custom Field
                            </DialogTitle>
                        </DialogHeader>

                        <div className="space-y-6 py-4">
                            {/* Field Name */}
                            <div className="relative space-y-2">
                                <Label
                                    htmlFor="fieldName"
                                >
                                    Field Name *
                                </Label>

                                <Input
                                    id="fieldName"
                                    type="text"
                                    value={newField.name}
                                    onChange={(e) =>
                                        setNewField((prev) => ({
                                            ...prev,
                                            name: e.target.value,
                                        }))
                                    }
                                    className="w-full pr-8"
                                    placeholder="Enter field name"
                                />

                                {newField.required && (
                                    <span className="ms-0.5 text-danger-600">*</span>
                                )}
                            </div>

                            {/* Field Type */}
                            <div className="space-y-2">
                                <Label
                                    htmlFor="fieldType"
                                >
                                    Field Type *
                                </Label>
                                <Select
                                    value={newField.type}
                                    onValueChange={(value) =>
                                        setNewField((prev) => ({
                                            ...prev,
                                            type: value as CustomFieldType,
                                            options:
                                                value === 'dropdown' || value === 'radio' ? ['Option 1'] : undefined,
                                            defaultValue: '',
                                            fieldConfig: value === 'file' ? { allowedFileTypes: [], maxSizeMB: 5 } : undefined,
                                        }))
                                    }
                                >
                                    <SelectTrigger aria-label="Field Type *" className="w-full">
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        {CUSTOM_FIELD_TYPES.map((ft) => (
                                            <SelectItem key={ft.value} value={ft.value}>
                                                {ft.label}
                                            </SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                            </div>

                            {/* Required Field */}
                            <div className="space-y-2">
                                <Label className="text-sm font-medium text-gray-700">
                                    Required Field
                                </Label>
                                <div className="flex items-center space-x-3">
                                    <Switch aria-label="Required Field"
                                        checked={newField.required}
                                        onCheckedChange={(checked) =>
                                            setNewField((prev) => ({
                                                ...prev,
                                                required: checked,
                                            }))
                                        }
                                    />
                                    <span className="text-sm font-medium text-gray-900">
                                        {newField.required ? 'Required' : 'Optional'}
                                    </span>
                                </div>
                            </div>

                            {/* Initial Options for Dropdown / Radio */}
                            {(newField.type === 'dropdown' || newField.type === 'radio' || newField.type === 'multi_select') && (
                                <div className="space-y-2">
                                    <Label className="text-sm font-medium text-gray-700">
                                        Initial Options
                                    </Label>
                                    <div className="space-y-2">
                                        {newField.options?.map((option, index) => (
                                            <div key={index} className="flex items-center gap-2">
                                                <Input
                                                    type="text"
                                                    value={option}
                                                    onChange={(e) =>
                                                        setNewField((prev) => ({
                                                            ...prev,
                                                            options: prev.options?.map((opt, i) =>
                                                                i === index ? e.target.value : opt
                                                            ),
                                                        }))
                                                    }
                                                    className="flex-1"
                                                    placeholder={`Option ${index + 1}`}
                                                />
                                                <Button title={actionName('delete')}
                                                    onClick={() =>
                                                        setNewField((prev) => ({
                                                            ...prev,
                                                            options: prev.options?.filter(
                                                                (_, i) => i !== index
                                                            ),
                                                        }))
                                                    }
                                                    variant="destructive"
                                                    size="sm"
                                                    className="px-2 py-1"
                                                >
                                                    <Trash className="size-3" />
                                                </Button>
                                            </div>
                                        ))}
                                        <Button
                                            onClick={() =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    options: [
                                                        ...(prev.options || []),
                                                        `Option ${(prev.options?.length || 0) + 1}`,
                                                    ],
                                                }))
                                            }
                                            variant="outline"
                                            size="sm"
                                            className="flex items-center gap-2"
                                        >
                                            <Plus className="size-3" />
                                            Add Option
                                        </Button>
                                    </div>
                                </div>
                            )}

                            {/* Default Value — varies by field type */}
                            {newField.type && newField.type !== 'file' && (
                                <div className="space-y-2">
                                    <Label className="text-sm font-medium text-gray-700">
                                        Default Value (Optional)
                                    </Label>
                                    {newField.type === 'checkbox' ? (
                                        <div className="flex items-center gap-3">
                                            <Switch aria-label="Default Value (Optional)"
                                                checked={newField.defaultValue === 'true'}
                                                onCheckedChange={(checked) =>
                                                    setNewField((prev) => ({
                                                        ...prev,
                                                        defaultValue: checked ? 'true' : 'false',
                                                    }))
                                                }
                                            />
                                            <span className="text-sm text-gray-700">
                                                {newField.defaultValue === 'true' ? 'Checked' : 'Unchecked'}
                                            </span>
                                        </div>
                                    ) : newField.type === 'dropdown' || newField.type === 'radio' || newField.type === 'multi_select' ? (
                                        <Select
                                            value={newField.defaultValue || ''}
                                            onValueChange={(value) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    defaultValue: value,
                                                }))
                                            }
                                        >
                                            <SelectTrigger aria-label="Default Value (Optional)" className="w-full">
                                                <SelectValue placeholder="Select default option" />
                                            </SelectTrigger>
                                            <SelectContent>
                                                {(newField.options || []).filter((o) => o.trim().length > 0).map((opt, i) => (
                                                    <SelectItem key={`${opt}-${i}`} value={opt}>
                                                        {opt}
                                                    </SelectItem>
                                                ))}
                                            </SelectContent>
                                        </Select>
                                    ) : newField.type === 'date' ? (
                                        <Input aria-label="Default Value (Optional)"
                                            type="date"
                                            value={newField.defaultValue || ''}
                                            onChange={(e) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    defaultValue: e.target.value,
                                                }))
                                            }
                                            className="w-full"
                                        />
                                    ) : newField.type === 'textarea' ? (
                                        <textarea
                                            value={newField.defaultValue || ''}
                                            onChange={(e) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    defaultValue: e.target.value,
                                                }))
                                            }
                                            rows={3}
                                            placeholder="Enter default value"
                                            className="min-h-[60px] w-full rounded-md border border-neutral-300 px-3 py-2 text-sm"
                                        />
                                    ) : (
                                        <Input
                                            type={
                                                newField.type === 'number'
                                                    ? 'number'
                                                    : newField.type === 'email'
                                                        ? 'email'
                                                        : newField.type === 'url'
                                                            ? 'url'
                                                            : newField.type === 'phone'
                                                                ? 'tel'
                                                                : 'text'
                                            }
                                            value={newField.defaultValue || ''}
                                            onChange={(e) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    defaultValue: e.target.value,
                                                }))
                                            }
                                            placeholder="Enter default value"
                                            className="w-full"
                                        />
                                    )}
                                </div>
                            )}

                            {/* File Upload Configuration */}
                            {newField.type === 'file' && (
                                <div className="space-y-3">
                                    <Label className="text-sm font-medium text-gray-700">
                                        Allowed File Types (select at least one, or leave empty for all)
                                    </Label>
                                    <div className="flex flex-wrap gap-2">
                                        {[
                                            'pdf', 'doc', 'docx', 'xls', 'xlsx', 'csv',
                                            'png', 'jpg', 'jpeg', 'gif', 'svg',
                                            'mp4', 'mp3', 'zip', 'txt',
                                        ].map((ext) => {
                                            const allowed = newField.fieldConfig?.allowedFileTypes || [];
                                            const isSelected = allowed.includes(ext);
                                            return (
                                                <label key={ext} className="flex cursor-pointer items-center gap-1 rounded border border-gray-200 px-2 py-1 text-xs">
                                                    <Checkbox aria-label={actionName('selectRow')}
                                                        checked={isSelected}
                                                        onCheckedChange={() =>
                                                            setNewField((prev) => {
                                                                const current = prev.fieldConfig?.allowedFileTypes || [];
                                                                const next = current.includes(ext)
                                                                    ? current.filter((t) => t !== ext)
                                                                    : [...current, ext];
                                                                return {
                                                                    ...prev,
                                                                    fieldConfig: {
                                                                        ...(prev.fieldConfig || {}),
                                                                        allowedFileTypes: next,
                                                                    },
                                                                };
                                                            })
                                                        }
                                                    />
                                                    <span>{ext.toUpperCase()}</span>
                                                </label>
                                            );
                                        })}
                                    </div>
                                    <div className="space-y-1">
                                        <Label>
                                            Max File Size (MB)
                                        </Label>
                                        <Input aria-label="Max File Size (MB)"
                                            type="number"
                                            value={newField.fieldConfig?.maxSizeMB ?? 5}
                                            onChange={(e) =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    fieldConfig: {
                                                        ...(prev.fieldConfig || {}),
                                                        maxSizeMB: Number(e.target.value) || 5,
                                                    },
                                                }))
                                            }
                                            className="w-32"
                                            min={1}
                                        />
                                    </div>
                                </div>
                            )}

                            {/* Visibility Settings */}
                            <div className="space-y-3">
                                <Label className="text-sm font-medium text-gray-700">
                                    Where should this field appear?
                                </Label>
                                <div className="grid grid-cols-2 gap-3">
                                    {visibilityLabels.map(({ key, label, icon: Icon }) => (
                                        <Card
                                            key={key}
                                            className="cursor-pointer rounded-lg border border-gray-200 p-3 transition-colors hover:bg-gray-50"
                                            onClick={() =>
                                                setNewField((prev) => ({
                                                    ...prev,
                                                    visibility: {
                                                        ...prev.visibility!,
                                                        [key]: !prev.visibility?.[
                                                            key as keyof FieldVisibility
                                                        ],
                                                    },
                                                }))
                                            }
                                        >
                                            <div className="flex items-center gap-3">
                                                <Checkbox aria-label={label}
                                                    checked={
                                                        newField.visibility?.[
                                                            key as keyof FieldVisibility
                                                        ] || false
                                                    }
                                                    onCheckedChange={(checked) =>
                                                        setNewField((prev) => ({
                                                            ...prev,
                                                            visibility: {
                                                                ...prev.visibility!,
                                                                [key]: checked,
                                                            },
                                                        }))
                                                    }
                                                />
                                                <Icon className="size-4 text-gray-500" />
                                                <span className="text-sm text-gray-700">
                                                    {label}
                                                </span>
                                            </div>
                                        </Card>
                                    ))}
                                </div>
                            </div>
                        </div>

                        <DialogFooter>
                            <Button onClick={() => setShowAddModal(false)} variant="outline">
                                Cancel
                            </Button>
                            <MyButton onClick={handleAddCustomField} disable={!newField.name}>
                                Add Field
                            </MyButton>
                        </DialogFooter>
                    </DialogContent>
                </Dialog>

                {/* System Field Mapping Section */}
                <SystemToCustomFieldMapping />

                {/* Cascade Delete Dialog */}
                <CustomFieldDeleteDialog
                    open={deleteDialogOpen}
                    onOpenChange={setDeleteDialogOpen}
                    fieldName={deleteDialogFieldName}
                    fieldId={deleteDialogFieldId}
                    instituteId={getInstituteId() ?? ''}
                    onDeleteComplete={handleDeleteDialogComplete}
                />
            </div>
        </DndContext>
    );
};

export default CustomFieldsSettings;
