package vacademy.io.admin_core_service.features.documents.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.features.documents.dto.DeleteDocumentsDTO;
import vacademy.io.admin_core_service.features.documents.dto.DocumentDTO;
import vacademy.io.admin_core_service.features.documents.entity.Document;
import vacademy.io.admin_core_service.features.documents.enums.DocumentAccessTypeEnum;
import vacademy.io.admin_core_service.features.documents.enums.DocumentStatusEnum;
import vacademy.io.admin_core_service.features.documents.enums.FolderStatusEnum;
import vacademy.io.admin_core_service.features.documents.repository.DocumentRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Arrays;
import java.util.List;

@Slf4j
@Service
public class DocumentService {
    private final DocumentRepository documentRepository;

    public DocumentService(DocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    public String addDocuments(List<DocumentDTO> addDocuments, String userId, CustomUserDetails user) {
        documentRepository.saveAll(newDocuments(addDocuments, user));
        return "Documents added successfully";
    }

    public String deleteDocuments(DeleteDocumentsDTO deleteDocumentsDTO, String userId, CustomUserDetails user) {
        List<String> ids = getIds(deleteDocumentsDTO.getCommaSeparatedIds());
        List<Document> documents = documentRepository.findAllById(ids);
        for (Document document : documents) {
            document.setStatus(DocumentStatusEnum.DELETED.name());
        }
        documentRepository.saveAll(documents);
        return "Documents deleted successfully";
    }

    public List<String> getIds(String commaSeparatedIds) {
        return Arrays.stream(commaSeparatedIds.split(",")).toList();
    }

    public List<DocumentDTO> getDocumentsByUserIdAndFolderId(String userId, String folderId) {
        return documentRepository.findByUserIdAndFolderIdAndStatusNotAndAccessTypeIn(userId, folderId, DocumentStatusEnum.DELETED.name(), List.of(DocumentAccessTypeEnum.BOTH.name(), DocumentAccessTypeEnum.ADMIN.name())).stream().map(document -> document.mapToDocumentDTO()).toList();
    }

    public List<DocumentDTO> getDocumentsByUserId(String userId) {
        return documentRepository.findByUserIdAndStatusNotAndAccessTypeInAndFolder_StatusNot(userId, DocumentStatusEnum.DELETED.name(), List.of(DocumentAccessTypeEnum.BOTH.name(), DocumentAccessTypeEnum.ADMIN.name()), FolderStatusEnum.DELETED.name()).stream().map(document -> document.mapToDocumentDTO()).toList();
    }

    public DocumentDTO addDocument(DocumentDTO documentDTO, String userId, CustomUserDetails user) {
        Document document = newDocuments(List.of(documentDTO), user).get(0);
        document.setUserId(userId);
        Document savedDocument = documentRepository.save(document);
        return savedDocument.mapToDocumentDTO();
    }

    /**
     * The documents an add stores. Saved with an id from the body a document would go to the one that
     * has that id, so the ids are left out and every document gets a new one. The id of its folder
     * stays: it says where the document goes.
     */
    private static List<Document> newDocuments(List<DocumentDTO> added, CustomUserDetails user) {
        List<Document> documents = added.stream().map(Document::new).toList();
        long named = documents.stream().filter(document -> StringUtils.hasText(document.getId())).count();
        if (named > 0) {
            log.info("DOCUMENT_CREATE_ID_LEFT_OUT user={} ids={}",
                    InstituteStaffCheck.logId(user == null ? null : user.getUserId()), named);
        }
        documents.forEach(document -> document.setId(null));
        return documents;
    }
}
