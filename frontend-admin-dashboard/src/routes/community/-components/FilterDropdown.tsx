import { useState } from 'react';
import {
    Select,
    SelectTrigger,
    SelectValue,
    SelectContent,
    SelectItem,
} from '@/components/ui/select';
import { Level, Stream, Subject } from '@/types/community/types';
import { useEffect } from 'react';
import { useSelectedFilterStore } from '../-store/useSlectedFilterOption';
import { useTranslation } from 'react-i18next';
import { SearchField } from '@/components/design-system/search-field';

interface FilterLevelDropdownProps {
    placeholder?: string;
    FilterList: Level[];
}
interface FilterStreamDropdownProps {
    placeholder?: string;
    FilterList: Stream[];
}
interface FilterSubjectDropdownProps {
    placeholder?: string;
    FilterList: Subject[];
}
interface FilterDifficultiesDropdownProps {
    placeholder?: string;
    FilterList: string[];
}

export const FilterStreamDropdown = ({
    placeholder,
    FilterList,
}: FilterStreamDropdownProps) => {
    const { t } = useTranslation('communityFilterDropdown');
    const [selectedValue, setSelectedValue] = useState<string>('');
    const { setSelected } = useSelectedFilterStore();
    useEffect(() => {
        if (selectedValue) {
            const selectedStream = FilterList.find((option) => option.streamId === selectedValue);
            if (selectedStream) {
                setSelected('stream', {
                    streamId: selectedStream.streamId,
                    streamName: selectedStream.streamName,
                });
            }
        }
    }, [selectedValue, FilterList, setSelected]);

    return (
        <Select value={selectedValue} onValueChange={setSelectedValue}>
            <SelectTrigger className="w-full sm:w-52">
                <SelectValue placeholder={placeholder ?? t('selectOption')} />
            </SelectTrigger>
            <SelectContent>
                {FilterList.map((option) => (
                    <SelectItem key={option.streamId} value={option.streamId}>
                        {option.streamName} {/* Display Name, but use ID as value */}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};

export const FilterLevelDropdown = ({
    placeholder,
    FilterList,
}: FilterLevelDropdownProps) => {
    const { t } = useTranslation('communityFilterDropdown');
    const [selectedValue, setSelectedValue] = useState<string>('');
    const { setSelected } = useSelectedFilterStore();
    useEffect(() => {
        if (selectedValue) {
            const selectedLevel = FilterList.find((option) => option.levelId === selectedValue);
            if (selectedLevel) {
                setSelected('level', {
                    levelId: selectedLevel.levelId,
                    levelName: selectedLevel.levelName,
                });
            }
        }
    }, [selectedValue, FilterList, setSelected]);
    return (
        <Select value={selectedValue} onValueChange={setSelectedValue}>
            <SelectTrigger className="w-full sm:w-52">
                <SelectValue placeholder={placeholder ?? t('selectOption')} />
            </SelectTrigger>
            <SelectContent>
                {FilterList.map((option) => (
                    <SelectItem key={option.levelId} value={option.levelId}>
                        {option.levelName} {/* Display Name, but use ID as value */}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};

export const FilterSubjectDropdown = ({
    placeholder,
    FilterList,
}: FilterSubjectDropdownProps) => {
    const { t } = useTranslation('communityFilterDropdown');
    const [selectedValue, setSelectedValue] = useState<string>('');
    const { setSelected } = useSelectedFilterStore();
    useEffect(() => {
        if (selectedValue) {
            const selectedSubject = FilterList.find((option) => option.subjectId === selectedValue);
            if (selectedSubject) {
                setSelected('subject', {
                    subjectId: selectedSubject.subjectId,
                    subjectName: selectedSubject.subjectName,
                });
            }
        }
    }, [selectedValue, FilterList, setSelected]);

    return (
        <Select value={selectedValue} onValueChange={setSelectedValue}>
            <SelectTrigger className="w-full sm:w-52">
                <SelectValue placeholder={placeholder ?? t('selectOption')} />
            </SelectTrigger>
            <SelectContent>
                {FilterList.map((option) => (
                    <SelectItem key={option.subjectId} value={option.subjectId}>
                        {option.subjectName} {/* Display Name, but use ID as value */}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};
export const FilterDifficultiesDropdown = ({
    placeholder,
    FilterList,
}: FilterDifficultiesDropdownProps) => {
    const { t } = useTranslation('communityFilterDropdown');
    const [selectedValue, setSelectedValue] = useState<string>('');
    const { setSelected } = useSelectedFilterStore();
    useEffect(() => {
        if (selectedValue) {
            setSelected('difficulty', selectedValue);
        }
    }, [selectedValue, FilterList, setSelected]);

    return (
        <Select value={selectedValue} onValueChange={setSelectedValue}>
            <SelectTrigger className="w-full sm:w-52">
                <SelectValue placeholder={placeholder ?? t('selectOption')} />
            </SelectTrigger>
            <SelectContent>
                {FilterList.map((option) => (
                    <SelectItem key={option} value={option}>
                        {option} {/* Display Name, but use ID as value */}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};
export const FilterTypesDropdown = ({
    placeholder,
    FilterList,
}: FilterDifficultiesDropdownProps) => {
    const { t } = useTranslation('communityFilterDropdown');
    const [selectedValue, setSelectedValue] = useState<string>('');
    const { setSelected } = useSelectedFilterStore();
    useEffect(() => {
        if (selectedValue) {
            setSelected('type', selectedValue);
        }
    }, [selectedValue, FilterList, setSelected]);

    return (
        <Select value={selectedValue} onValueChange={setSelectedValue}>
            <SelectTrigger className="w-full sm:w-52">
                <SelectValue placeholder={placeholder ?? t('selectOption')} />
            </SelectTrigger>
            <SelectContent>
                {FilterList.map((option) => (
                    <SelectItem key={option} value={option}>
                        {option} {/* Display Name, but use ID as value */}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};

export const SearchableFilterDropdown = () => {
    const { t } = useTranslation('communityFilterDropdown');
    const [search, setSearch] = useState('');
    const options = [
        { label: 'Light', value: 'light' },
        { label: 'Dark', value: 'dark' },
        { label: 'System', value: 'system' },
    ];

    const filteredOptions = options.filter((option) =>
        option.label.toLowerCase().includes(search.toLowerCase())
    );

    return (
        <Select>
            <SelectTrigger aria-label={t('theme')} className="w-[180px]">
                <SelectValue placeholder={t('theme')} />
            </SelectTrigger>
            <SelectContent>
                {/* Search Input */}
                <div className="p-2">
                    <SearchField
                        value={search}
                        onChange={(e) => setSearch(e.target.value)}
                        onClear={() => setSearch('')}
                        placeholder={t('searchPlaceholder')}
                        fill
                    />
                </div>

                {/* Filtered Options */}
                {filteredOptions.length > 0 ? (
                    filteredOptions.map((option) => (
                        <SelectItem key={option.value} value={option.value}>
                            {option.label}
                        </SelectItem>
                    ))
                ) : (
                    <div className="p-2 text-sm text-gray-500">{t('noResultsFound')}</div>
                )}
            </SelectContent>
        </Select>
    );
};
