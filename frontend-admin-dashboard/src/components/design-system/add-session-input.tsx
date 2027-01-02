import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Plus, X } from '@phosphor-icons/react';
import { Dispatch, SetStateAction, useState } from 'react';
import { getTerminology } from '../common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { actionName } from '@/lib/action-names';

interface AddSessionInputProps {
    newSessionName: string;
    setNewSessionName: Dispatch<SetStateAction<string>>;
    newSessionStartDate: string;
    setNewSessionStartDate: Dispatch<SetStateAction<string>>;
    handleAddSession: (sessionName: string, startDate: string) => void;
}

export const AddSessionInput = ({
    newSessionName,
    setNewSessionName,
    newSessionStartDate,
    setNewSessionStartDate,
    handleAddSession,
}: AddSessionInputProps) => {
    const [showNewSessionInput, setShowNewSessionInput] = useState(false);
    return (
        <>
            {showNewSessionInput ? (
                <div className="flex items-end gap-4">
                    <div className="flex flex-col gap-4">
                        <MyInput
                            inputType="text"
                            inputPlaceholder="Eg. 2024-2025"
                            className="w-60"
                            input={newSessionName}
                            onChangeFunction={(e) => setNewSessionName(e.target.value)}
                            required={true}
                            label={`New ${getTerminology(ContentTerms.Session, SystemTerms.Session)}`}
                        />
                        <MyInput
                            inputType="date"
                            inputPlaceholder="DD/MM/YYYY"
                            className="w-60"
                            input={newSessionStartDate}
                            onChangeFunction={(e) => setNewSessionStartDate(e.target.value)}
                            required={true}
                            label="Start Date"
                        />
                    </div>
                    <div className="flex items-center gap-4">
                        <MyButton
                            title={actionName('add')}
                            onClick={() => {
                                if (newSessionName && newSessionStartDate) {
                                    handleAddSession(newSessionName, newSessionStartDate);
                                    setNewSessionName('');
                                    setNewSessionStartDate('');
                                    setShowNewSessionInput(false);
                                }
                            }}
                            buttonType="primary"
                            layoutVariant="icon"
                            scale="small"
                        >
                            <Plus />
                        </MyButton>
                        <MyButton
                            title={actionName('close')}
                            onClick={() => {
                                setShowNewSessionInput(false);
                            }}
                            buttonType="secondary"
                            layoutVariant="icon"
                            scale="small"
                        >
                            <X />
                        </MyButton>
                    </div>
                </div>
            ) : (
                <MyButton
                    onClick={() => setShowNewSessionInput(true)}
                    buttonType="text"
                    layoutVariant="default"
                    scale="small"
                    id="add-session-button"
                    className="w-fit text-primary-500 hover:bg-white active:bg-white"
                >
                    <Plus /> Add{' '}
                    {getTerminology(ContentTerms.Session, SystemTerms.Session).toLocaleLowerCase()}
                </MyButton>
            )}
        </>
    );
};
