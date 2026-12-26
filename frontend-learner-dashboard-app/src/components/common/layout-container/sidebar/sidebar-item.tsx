import { CollapsibleItem } from "./collapsible-item";
import { NonCollapsibleItem } from "./non-collapsible-item";
import { SidebarItemProps } from "@/types/layout-container-types";

export const SidebarItem = ({ icon, title, to, subItems, onClick, badgeCount, navRoutes, tone }: SidebarItemProps) => {
    return subItems && subItems.length > 0 ? (
        <CollapsibleItem icon={icon} title={title} to={to} subItems={subItems} onClick={onClick} tone={tone} />
    ) : (
        <NonCollapsibleItem icon={icon} title={title} to={to} onClick={onClick} badgeCount={badgeCount} navRoutes={navRoutes} tone={tone} />
    );
};
