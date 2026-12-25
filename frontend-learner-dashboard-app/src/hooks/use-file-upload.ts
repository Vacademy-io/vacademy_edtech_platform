// hooks/use-file-upload.ts
import { useMutation } from "@tanstack/react-query";
import {
  UploadFileInS3,
  UploadFilePublic,
  getPublicUrl,
  getPublicUrlWithoutLogin,
  getPublicUrls,
} from "@/services/upload_file";

export const useFileUpload = () => {
  const uploadMutation = useMutation({
    mutationFn: async ({
      file,
      setIsUploading,
      userId,
      source,
      sourceId,
      onUploadProgress,
      // publicUrl,
    }: {
      file: File;
      setIsUploading: React.Dispatch<React.SetStateAction<boolean>>;
      userId: string;
      source?: string;
      sourceId?: string;
      publicUrl?: boolean;
      /** 0–99 while the file is sent, 100 once it is saved. */
      onUploadProgress?: (percent: number) => void;
    }) => {
      try {
        return await UploadFileInS3(
          file,
          setIsUploading,
          userId,
          source,
          sourceId,
          onUploadProgress
          // publicUrl,
        );
      } catch (error) {
        console.error("Upload error:", error);
        throw error;
      }
    },
  });

  const getUrlMutation = useMutation({
    mutationFn: async (fileId: string) => {
      try {
        return await getPublicUrl(fileId);
      } catch (error) {
        console.error("Get URL error:", error);
        throw error;
      }
    },
  });

  const getMultipleUrlMutation = useMutation({
    mutationFn: async (fileIds: string) => {
      try {
        return await getPublicUrls(fileIds);
      } catch (error) {
        console.error("Get URL error:", error);
        throw error;
      }
    },
  });

  const publicUploadMutation = useMutation({
    mutationFn: async ({
      file,
      source,
      sourceId,
      formId,
    }: {
      file: File;
      source?: string;
      sourceId?: string;
      formId?: string;
    }) => {
      try {
        return await UploadFilePublic(file, source, sourceId, formId);
      } catch (error) {
        console.error("Public upload error:", error);
        throw error;
      }
    },
  });

  const publicGetUrlMutation = useMutation({
    mutationFn: async (fileId: string) => {
      try {
        return await getPublicUrlWithoutLogin(fileId);
      } catch (error) {
        console.error("Public get URL error:", error);
        throw error;
      }
    },
  });

  return {
    uploadFile: uploadMutation.mutateAsync,
    uploadFilePublic: publicUploadMutation.mutateAsync,
    getPublicUrl: getUrlMutation.mutateAsync,
    getPublicUrlWithoutLogin: publicGetUrlMutation.mutateAsync,
    getMultiplePublicUrl: getMultipleUrlMutation.mutateAsync,
    isUploading: uploadMutation.isPending || publicUploadMutation.isPending,
    isGettingUrl: getUrlMutation.isPending || publicGetUrlMutation.isPending,
    error: uploadMutation.error || getUrlMutation.error || publicUploadMutation.error,
  };
};
