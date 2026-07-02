import { useEffect, useState } from "react";
import { createFileRoute } from "@tanstack/react-router";
import { useDomainRouting } from "@/hooks/use-domain-routing";
import { getPublicUrlWithoutLogin } from "@/services/upload_file";
import {
  fetchPublicCourseLeaderboard,
  type CourseLeaderboardData,
} from "@/services/course-leaderboard";
import { PublicLeaderboardView } from "../-components/PublicLeaderboardView";

export const Route = createFileRoute("/leaderboard/$packageSessionId/")({
  component: PublicCourseLeaderboardPage,
});

function PublicCourseLeaderboardPage() {
  const { packageSessionId } = Route.useParams();
  const { instituteId, instituteName, instituteLogoFileId, isLoading: brandingLoading } =
    useDomainRouting();

  const [logoUrl, setLogoUrl] = useState<string>("");
  const [data, setData] = useState<CourseLeaderboardData | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);

  useEffect(() => {
    if (!instituteLogoFileId) return;
    let active = true;
    getPublicUrlWithoutLogin(instituteLogoFileId)
      .then((u) => active && setLogoUrl(u || ""))
      .catch(() => {});
    return () => {
      active = false;
    };
  }, [instituteLogoFileId]);

  useEffect(() => {
    if (brandingLoading) return;
    if (!instituteId || !packageSessionId) {
      setError(true);
      setLoading(false);
      return;
    }
    let active = true;
    setLoading(true);
    setError(false);
    fetchPublicCourseLeaderboard(packageSessionId, instituteId)
      .then((d) => {
        if (!active) return;
        if (!d) setError(true);
        setData(d);
      })
      .catch(() => active && setError(true))
      .finally(() => active && setLoading(false));
    return () => {
      active = false;
    };
  }, [instituteId, packageSessionId, brandingLoading]);

  return (
    <PublicLeaderboardView
      logoUrl={logoUrl}
      instituteName={instituteName}
      subtitle={data?.courseName}
      data={data}
      loading={brandingLoading || loading}
      error={error}
    />
  );
}
