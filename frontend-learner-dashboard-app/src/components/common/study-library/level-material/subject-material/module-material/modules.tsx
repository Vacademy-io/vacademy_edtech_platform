import EmptyModulesImage from "@/assets/svgs/empty_modules_image.svg";
import { ModuleCard } from "./module-card"
import { useSidebar } from "@/components/ui/sidebar"
import { ModulesWithChapters } from "@/stores/study-library/use-modules-with-chapters-store";
import { useEffect, useState } from "react";
import { getTerminologyPlural } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { useTranslation } from "react-i18next";

interface ModulesProps {
    modules: ModulesWithChapters[] | null;
}

export const Modules = ({modules: initialModules }:ModulesProps) => {

    const { t } = useTranslation("studyContent");
    const [modules, setModules] = useState<ModulesWithChapters[] | null>(initialModules);
    const {open} = useSidebar();

    useEffect(() => {
        setModules(initialModules);
    }, [initialModules]);

    return(
        <div className=" w-full flex flex-col items-center justify-center">
        {!modules?.length && (
            <div className="flex w-full h-screen-70 flex-col items-center justify-center gap-8 rounded-lg">
                    <EmptyModulesImage />
                    <div>{t("modules.emptyState", { modules: getTerminologyPlural(ContentTerms.Modules, SystemTerms.Modules) })}</div>
                </div>
            )}
            <div className={`grid xs:grid-cols-1 md-tablets:grid-cols-2 ${open?"sm:grid-cols-1":"sm:grid-cols-2"} gap-6 w-full`}>
                {modules?.map((moduleWithChapters, index) => (
                    <ModuleCard
                        key={index}
                        module={moduleWithChapters}
                    />
                ))}
            </div>
        </div>
    )
}