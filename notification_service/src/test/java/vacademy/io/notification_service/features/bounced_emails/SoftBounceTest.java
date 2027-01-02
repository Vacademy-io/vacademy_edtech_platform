package vacademy.io.notification_service.features.bounced_emails;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.bounced_emails.entity.BouncedEmail;
import vacademy.io.notification_service.features.bounced_emails.repository.BouncedEmailRepository;
import vacademy.io.notification_service.features.bounced_emails.service.BouncedEmailService;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Q2: a soft bounce (mailbox full) is recorded but never blocks the address. */
class SoftBounceTest {

    private BouncedEmailRepository repository;
    private BouncedEmailService service;

    @BeforeEach
    void setUp() {
        repository = mock(BouncedEmailRepository.class);
        service = new BouncedEmailService(repository);
        when(repository.save(any(BouncedEmail.class))).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
    }

    @Test
    void transientIsRecordedNotBlocked() {
        BouncedEmail saved = service.addBouncedEmail("Lead@Example.com", "Transient", "MailboxFull", "full", "m1", "l1");
        assertFalse(saved.getIsActive());
        // The cache answers for the next five minutes: it must say not blocked.
        assertFalse(service.isEmailBlocked("lead@example.com"));
        verify(repository, never()).isEmailBlocked(anyString());
    }

    @Test
    void permanentBlocks() {
        BouncedEmail saved = service.addBouncedEmail("gone@example.com", "Permanent", "General", "no such user", "m1", "l1");
        assertTrue(saved.getIsActive());
        assertTrue(service.isEmailBlocked("gone@example.com"));
    }

    @Test
    void aSoftBounceNeverLiftsAHardBlock() {
        BouncedEmail hard = new BouncedEmail("gone@example.com", "Permanent", "General", "no such user", "m0", "l0");
        hard.setIsActive(true);
        when(repository.findByEmailIgnoreCase("gone@example.com")).thenReturn(Optional.of(hard));

        BouncedEmail after = service.addBouncedEmail("gone@example.com", "Transient", "General", "busy", "m1", "l1");

        assertTrue(after.getIsActive());
        assertEquals("Permanent", after.getBounceType());
        verify(repository, never()).save(any(BouncedEmail.class));
    }

    @Test
    void anOldSoftBlockIsLiftedByTheNextSoftBounce() {
        BouncedEmail oldSoft = new BouncedEmail("full@example.com", "Transient", "MailboxFull", "full", "m0", "l0");
        oldSoft.setIsActive(true);
        when(repository.findByEmailIgnoreCase("full@example.com")).thenReturn(Optional.of(oldSoft));

        BouncedEmail after = service.addBouncedEmail("full@example.com", "Transient", "MailboxFull", "full", "m1", "l1");

        assertFalse(after.getIsActive());
    }
}
