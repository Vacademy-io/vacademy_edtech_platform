package vacademy.io.admin_core_service.features.fee_management.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInviteToPaymentOptionService;
import vacademy.io.admin_core_service.features.fee_management.dto.ComplexPaymentOptionDTO;
import vacademy.io.admin_core_service.features.fee_management.entity.ComplexPaymentOption;
import vacademy.io.admin_core_service.features.fee_management.repository.AftInstallmentRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.AssignedFeeValueRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.ComplexPaymentOptionRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.FeeTypeRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A batch with invite links but no DEFAULT one used to make creating any fee plan for it fail. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FeePlanWithoutDefaultInviteTest {

    @Mock private ComplexPaymentOptionRepository cpoRepository;
    @Mock private FeeTypeRepository feeTypeRepository;
    @Mock private AssignedFeeValueRepository assignedFeeValueRepository;
    @Mock private AftInstallmentRepository aftInstallmentRepository;
    @Mock private PackageSessionLearnerInvitationToPaymentOptionRepository bridgeRepository;
    @Mock private PackageSessionEnrollInviteToPaymentOptionService linkService;
    @Mock private EnrollInviteRepository enrollInviteRepository;
    @Mock private PaymentOptionService paymentOptionService;
    @InjectMocks private FeeManagementService service;

    @BeforeEach
    void setUp() {
        ComplexPaymentOption cpo = new ComplexPaymentOption();
        cpo.setId("cpo");
        when(cpoRepository.save(any())).thenReturn(cpo);
        when(cpoRepository.findByIdAndStatusNot("cpo", "DELETED")).thenReturn(Optional.of(cpo));
        when(feeTypeRepository.findByCpoIdAndStatusNot(anyString(), anyString(), any())).thenReturn(Page.empty());
        when(enrollInviteRepository.findLatestForPackageSessionWithFilters(anyString(), any(), any(), any()))
                .thenReturn(Optional.empty());
    }

    private ComplexPaymentOptionDTO create(String... batches) {
        return service.createCpo(ComplexPaymentOptionDTO.builder().name("B&WSSC").instituteId("inst")
                .packageSessionLinks(java.util.Arrays.stream(batches)
                        .map(b -> ComplexPaymentOptionDTO.PackageSessionLinkDTO.builder().packageSessionId(b).build())
                        .toList())
                .build(), null);
    }

    @Test
    void thePlanIsCreatedWithoutALink() {
        assertEquals("cpo", create("no-default").getId());
        verify(paymentOptionService).findOrCreateMirrorForCpo(any());
        verify(linkService, never()).assignCpoToPackageSession(any(), any());
    }

    @Test
    void aBatchThatHasADefaultInviteIsStillLinked() {
        EnrollInvite invite = new EnrollInvite();
        invite.setId("default-invite");
        when(enrollInviteRepository.findLatestForPackageSessionWithFilters(eq("has-default"), any(), any(), any()))
                .thenReturn(Optional.of(invite));

        create("no-default", "has-default");

        verify(linkService, times(1)).assignCpoToPackageSession(eq("default-invite"), any());
    }
}
