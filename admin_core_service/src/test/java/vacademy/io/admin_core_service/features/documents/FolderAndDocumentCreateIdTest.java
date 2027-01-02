package vacademy.io.admin_core_service.features.documents;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.GeneratedIdTable;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.documents.dto.DocumentDTO;
import vacademy.io.admin_core_service.features.documents.dto.FolderDTO;
import vacademy.io.admin_core_service.features.documents.entity.Document;
import vacademy.io.admin_core_service.features.documents.entity.Folder;
import vacademy.io.admin_core_service.features.documents.repository.DocumentRepository;
import vacademy.io.admin_core_service.features.documents.repository.FolderRepository;
import vacademy.io.admin_core_service.features.documents.service.DocumentService;
import vacademy.io.admin_core_service.features.documents.service.FolderService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The add routes of folders and documents add. An id in the body is left out: the folder or document
 * that has it stays as it is, and the added one gets an id of its own.
 */
class FolderAndDocumentCreateIdTest {

    private static final CustomUserDetails CALLER = SignedInCaller.of("user-1").principal();

    private final GeneratedIdTable<Folder> folders = new GeneratedIdTable<>(Folder::getId, Folder::setId);
    private final GeneratedIdTable<Document> documents = new GeneratedIdTable<>(Document::getId, Document::setId);
    private final FolderRepository folderRepository = mock(FolderRepository.class);
    private final DocumentRepository documentRepository = mock(DocumentRepository.class);
    private final FolderService folderService = new FolderService(folderRepository);
    private final DocumentService documentService = new DocumentService(documentRepository);
    private final Folder storedFolder = new Folder(folder("folder-1", "Stored", "user-2"));
    private final Document storedDocument = new Document(document("document-1", "Stored", "user-2"));
    private LogLines folderLog;
    private LogLines documentLog;

    @BeforeEach
    void setUp() {
        folders.holds(storedFolder);
        documents.holds(storedDocument);
        when(folderRepository.save(any(Folder.class))).thenAnswer(call -> folders.save(call.getArgument(0)));
        when(folderRepository.saveAll(any())).thenAnswer(call -> folders.saveAll(call.getArgument(0)));
        when(documentRepository.save(any(Document.class))).thenAnswer(call -> documents.save(call.getArgument(0)));
        when(documentRepository.saveAll(any())).thenAnswer(call -> documents.saveAll(call.getArgument(0)));
        folderLog = LogLines.of(FolderService.class);
        documentLog = LogLines.of(DocumentService.class);
    }

    @AfterEach
    void tearDown() {
        folderLog.close();
        documentLog.close();
    }

    private static FolderDTO folder(String id, String name, String userId) {
        FolderDTO dto = new FolderDTO();
        dto.setId(id);
        dto.setName(name);
        dto.setUserId(userId);
        return dto;
    }

    private static DocumentDTO document(String id, String name, String userId) {
        DocumentDTO dto = new DocumentDTO();
        dto.setId(id);
        dto.setName(name);
        dto.setUserId(userId);
        dto.setFileId("file-1");
        dto.setAccessType("PRIVATE");
        dto.setFolder(folder("folder-1", "Stored", "user-2"));
        return dto;
    }

    private void assertStoredStay() {
        assertSame(storedFolder, folders.row("folder-1"));
        assertEquals("Stored", storedFolder.getName());
        assertEquals("user-2", storedFolder.getUserId());
        assertSame(storedDocument, documents.row("document-1"));
        assertEquals("Stored", storedDocument.getName());
        assertEquals("user-2", storedDocument.getUserId());
    }

    @Test
    @DisplayName("one folder: the folder that has the id stays, and the answer is the added one")
    void oneFolder() {
        FolderDTO added = folderService.addFolder(folder("folder-1", "New", "user-1"), "user-1", CALLER);

        assertEquals("generated-1", added.getId());
        assertEquals(List.of("folder-1", "generated-1"), folders.ids());
        assertEquals("New", folders.row("generated-1").getName());
        assertStoredStay();
        assertEquals(List.of("INFO FOLDER_CREATE_ID_LEFT_OUT user=user-1 ids=1"), folderLog.all());
    }

    @Test
    @DisplayName("several folders: one line with how many carried an id")
    void severalFolders() {
        folderService.addFolders(List.of(folder("folder-1", "A", "user-1"), folder(null, "B", "user-1"),
                folder("folder-9", "C", "user-1")), "user-1", CALLER);

        assertEquals(List.of("folder-1", "generated-1", "generated-2", "generated-3"), folders.ids());
        assertEquals(List.of("A", "B", "C"), folders.ids().stream().skip(1).map(id -> folders.row(id).getName()).toList());
        assertStoredStay();
        assertEquals(List.of("INFO FOLDER_CREATE_ID_LEFT_OUT user=user-1 ids=2"), folderLog.all());
    }

    @Test
    @DisplayName("one document: the document that has the id stays, and the added one goes to the folder the body names")
    void oneDocument() {
        DocumentDTO added = documentService.addDocument(document("document-1", "New", "user-1"), "user-1", CALLER);

        assertEquals("generated-1", added.getId());
        assertEquals(List.of("document-1", "generated-1"), documents.ids());
        assertEquals("New", documents.row("generated-1").getName());
        assertEquals("folder-1", documents.row("generated-1").getFolder().getId());
        assertStoredStay();
        assertEquals(List.of("INFO DOCUMENT_CREATE_ID_LEFT_OUT user=user-1 ids=1"), documentLog.all());
    }

    @Test
    @DisplayName("several documents: one line with how many carried an id")
    void severalDocuments() {
        documentService.addDocuments(List.of(document("document-1", "A", "user-1"), document("document-9", "B", "user-1"),
                document("", "C", "user-1")), "user-1", CALLER);

        assertEquals(List.of("document-1", "generated-1", "generated-2", "generated-3"), documents.ids());
        assertEquals("folder-1", documents.row("generated-3").getFolder().getId());
        assertStoredStay();
        assertEquals(List.of("INFO DOCUMENT_CREATE_ID_LEFT_OUT user=user-1 ids=2"), documentLog.all());
    }

    @Test
    @DisplayName("no ids: added, and no line")
    void noIds() {
        folderService.addFolder(folder(null, "A", "user-1"), "user-1", CALLER);
        folderService.addFolders(List.of(folder("", "B", "user-1")), "user-1", CALLER);
        documentService.addDocument(document(null, "A", "user-1"), "user-1", CALLER);
        documentService.addDocuments(List.of(document(" ", "B", "user-1")), "user-1", CALLER);

        assertEquals(List.of("folder-1", "generated-1", "generated-2"), folders.ids());
        assertEquals(List.of("document-1", "generated-1", "generated-2"), documents.ids());
        assertEquals(List.of(), folderLog.all());
        assertEquals(List.of(), documentLog.all());
    }
}
