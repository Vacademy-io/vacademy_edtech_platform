import { DateFilter } from './date-filter';
import { BatchFilter } from './batch-filter';
import { StatusFilter } from './status-filter';
import { TypeFilter } from './type-filter';
import { AssigneeFilter } from './assignee-filter';

export const Filters = () => (
    <div className="flex flex-wrap items-center gap-2">
        <StatusFilter />
        <TypeFilter />
        <AssigneeFilter />
        <BatchFilter />
        <DateFilter />
    </div>
);
