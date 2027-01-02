/* eslint-disable */
// @ts-nocheck
import { useEffect, useRef } from "react";
import { TokenKey } from "@/constants/auth/tokens";
import { GET_PRESENTATION } from "@/constants/urls";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { getTokenFromCookie } from "@/lib/auth/sessionUtility";
import { useQuery } from "@tanstack/react-query";
import axios from "axios";
import { getPublicUrl } from "@/services/upload_file";
import { SlideTypeEnum } from "../utils/types";
import { slideFromQuestion } from "../utils/questionPayload";

export interface LoadedPresentation {
    presentationId: string;
    slides: any[];
    /** Drawings whose file could not be read; kept as blank placeholders that save their old file. */
    failedSlideCount: number;
}

/**
 * Reads a deck and its slide contents. Does not touch the slide store: the editor applies
 * the result only for the deck it is showing, so a slow or failed fetch can never leave
 * another deck's slides in the editor.
 */
export const fetchPresentation = async (presentationId: string): Promise<LoadedPresentation> => {
    try {
        const accessToken = getTokenFromCookie(TokenKey.accessToken);
        if (!accessToken) throw new Error("Authentication required");

        // 1. Get presentation metadata
        const presResponse = await authenticatedAxiosInstance.get(GET_PRESENTATION, {
            params: { presentationId },
            headers: {
                Authorization: `Bearer ${accessToken}`
            }
        });

        if (!presResponse?.data || !presResponse.data.id) {
            throw new Error("Presentation not found");
        }

        const addedSlides = Array.isArray(presResponse.data.added_slides) ? presResponse.data.added_slides : [];
        const sortedSlides = [...addedSlides].sort((a, b) => a.slide_order - b.slide_order);

        const slidesData = [];
        let failedSlideCount = 0;

        // 2. Loop over slides and fetch each slide's content
        for (const slide of sortedSlides) {
            if (slide.source === 'question' && slide.added_question) {
                // Keeps the real question type (MCQM, ONE_WORD, NUMERIC...) and answer key.
                const fields = slideFromQuestion(slide.added_question);
                slidesData.push({
                    id: slide.id,
                    slide_order: slide.slide_order,
                    source_id: slide.content, // preserve so savePresentation can skip re-upload
                    ...fields,
                });
                continue;
            }
            try {
                // Excalidraw-based slides: content is a stored file
                const fileId = slide.content;
                const publicUrl = await getPublicUrl(fileId);
                if (!publicUrl) throw new Error("No URL for slide file");

                const s3Response = await axios.get(publicUrl, {
                    responseType: 'json',
                    headers: { 'Cache-Control': 'no-cache' },
                });

                const slideDataFromS3 = s3Response.data || {};

                const slideContent = {
                    elements: [],
                    appState: {},
                    files: null,
                    ...slideDataFromS3,
                    id: slide.id,
                    slide_order: slide.slide_order,
                    type: slideDataFromS3.type || SlideTypeEnum.Excalidraw,
                    source_id: slide.content, // preserve so savePresentation can skip re-upload
                };

                if (!Array.isArray(slideContent.elements)) slideContent.elements = [];
                if (typeof slideContent.appState !== 'object' || slideContent.appState === null) slideContent.appState = {};

                slidesData.push(slideContent);
            } catch (innerErr) {
                console.error(`Error loading content for slide ${slide.id}:`, innerErr);
                // Keep the slide in place with its stored file id. It is not marked
                // dirty, so saving reuses the old file instead of deleting or blanking it.
                failedSlideCount += 1;
                slidesData.push({
                    id: slide.id,
                    slide_order: slide.slide_order,
                    type: SlideTypeEnum.Excalidraw,
                    elements: [],
                    appState: {},
                    files: null,
                    source_id: slide.content,
                    loadFailed: true,
                });
            }
        }

        return { presentationId, slides: slidesData, failedSlideCount };
    } catch (error) {
        console.error("Error fetching presentation:", error);
        throw new Error(
            error.response?.data?.ex ||
            error.response?.data?.message ||
            error.message ||
            "Failed to fetch presentation"
        );
    }
};

export const useGetSinglePresentation = ({
    presentationId,
    onLoaded,
}: {
    presentationId: string,
    /** Called once per successful fetch of the deck currently shown. */
    onLoaded: (result: LoadedPresentation) => void,
}) => {
    const query = useQuery<LoadedPresentation>({
        queryKey: ["GET_PRESENTATION", presentationId],
        queryFn: () => fetchPresentation(presentationId),
        enabled: !!presentationId,
        refetchOnWindowFocus: false,
        // Always read fresh slides when the editor opens; never show a cached copy.
        staleTime: 0,
        gcTime: 0,
        retry: 1,
    });

    const onLoadedRef = useRef(onLoaded);
    onLoadedRef.current = onLoaded;
    const appliedRef = useRef<number>(0);

    useEffect(() => {
        const data = query.data;
        if (!data || query.isFetching) return;
        if (data.presentationId !== presentationId) return;
        if (appliedRef.current === query.dataUpdatedAt) return;
        appliedRef.current = query.dataUpdatedAt;
        onLoadedRef.current(data);
    }, [query.data, query.dataUpdatedAt, query.isFetching, presentationId]);

    return query;
};
