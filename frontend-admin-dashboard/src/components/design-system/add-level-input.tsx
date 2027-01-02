import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { Plus, X } from '@phosphor-icons/react';
import { Dispatch, SetStateAction, useState } from 'react';
import { getTerminology } from '../common/layout-container/sidebar/utils';
import { actionName } from '@/lib/action-names';

interface AddLevelInputProps {
    newLevelName: string;
    setNewLevelName: Dispatch<SetStateAction<string>>;
    newLevelDuration: number | null;
    setNewLevelDuration: Dispatch<SetStateAction<number | null>>;
    handleAddLevel: (levelName: string, durationInDays: number | null) => void;
    batchCreation?: boolean;
}

export const AddLevelInput = ({
    newLevelName,
    setNewLevelName,
    newLevelDuration,
    setNewLevelDuration,
    handleAddLevel,
    batchCreation = false,
}: AddLevelInputProps) => {
    const [showNewLevelInput, setShowNewLevelInput] = useState(false);
    return (
        <>
            {showNewLevelInput ? (
                <div className="ml-3 flex items-end gap-4">
                    <div className="flex flex-col gap-4">
                        <MyInput
                            inputType="text"
                            inputPlaceholder="Eg. 10th standard"
                            className="w-60"
                            input={newLevelName}
                            onChangeFunction={(e) => setNewLevelName(e.target.value)}
                            required={true}
                            label={getTerminology(ContentTerms.Level, SystemTerms.Level)}
                        />
                        <MyInput
                            inputType="number"
                            inputPlaceholder="Eg. 365 days"
                            className="w-60"
                            input={newLevelDuration?.toString() || ''}
                            onChangeFunction={(e) =>
                                setNewLevelDuration(Math.floor(Number(e.target.value)))
                            }
                            required={true}
                            label="Days"
                            step="1"
                            min="1"
                        />
                    </div>
                    <div className="flex items-center gap-4">
                        <MyButton
                            title={actionName('add')}
                            onClick={() => {
                                if (newLevelName) {
                                    handleAddLevel(newLevelName, newLevelDuration);
                                    if (!batchCreation) {
                                        setNewLevelName('');
                                        setNewLevelDuration(null);
                                        setShowNewLevelInput(false);
                                    }
                                }
                            }}
                            buttonType="primary"
                            layoutVariant="icon"
                            scale="small"
                            type="button"
                            disable={!newLevelName || !newLevelDuration}
                        >
                            <Plus />
                        </MyButton>
                        <MyButton
                            title={actionName('close')}
                            onClick={() => {
                                setShowNewLevelInput(false);
                            }}
                            buttonType="secondary"
                            layoutVariant="icon"
                            scale="small"
                            type="button"
                        >
                            <X />
                        </MyButton>
                    </div>
                </div>
            ) : (
                <MyButton
                    onClick={() => setShowNewLevelInput(true)}
                    buttonType="text"
                    layoutVariant="default"
                    scale="small"
                    id="add-level-button"
                    className="w-fit text-primary-500 hover:bg-white active:bg-white"
                >
                    <Plus /> Add {getTerminology(ContentTerms.Level, SystemTerms.Level)}
                </MyButton>
            )}
        </>
    );
};
