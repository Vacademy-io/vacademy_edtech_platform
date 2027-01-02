package vacademy.io.admin_core_service.features.centre;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.centre.service.CentreFilter;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The centre filter convention and the "one shared centre" decision; no database. */
class CentreFilterAndResolverTest {

    @Test
    void absentOrEmptyFilterIsOffAndAddsNothing() {
        for (List<String> requested : Arrays.asList(null, List.<String>of(), List.of(" "), Arrays.asList((String) null))) {
            CentreFilter filter = CentreFilter.of(requested);
            assertTrue(filter.isOff());
            assertFalse(filter.isActive());
            assertEquals("", filter.sql("b.sub_org_id"));
            assertTrue(filter.matches("any"));
            assertTrue(filter.matches(null));
        }
    }

    @Test
    void idsSelectThoseCentresOnly() {
        CentreFilter filter = CentreFilter.of(List.of("c1", " c2 ", "c1"));
        assertTrue(filter.isActive());
        assertEquals(List.of("c1", "c2"), filter.idsOrNoMatch());
        assertFalse(filter.includesNoCentre());
        assertTrue(filter.matches("c2"));
        assertFalse(filter.matches("c3"));
        assertFalse(filter.matches(null));
        assertEquals(" AND b.sub_org_id IN (:centreIds) ", filter.sql("b.sub_org_id"));
    }

    @Test
    void noneTokenSelectsRowsWithNoCentreAndCombinesWithIds() {
        CentreFilter onlyNone = CentreFilter.of(List.of("none"));
        assertTrue(onlyNone.isActive());
        assertTrue(onlyNone.includesNoCentre());
        assertEquals(List.of(CentreFilter.NO_MATCH), onlyNone.idsOrNoMatch());
        assertTrue(onlyNone.matches(null));
        assertFalse(onlyNone.matches("c1"));

        CentreFilter both = CentreFilter.of(List.of("NONE", "c1"));
        assertTrue(both.matches(null));
        assertTrue(both.matches("c1"));
        assertFalse(both.matches("c2"));
        assertEquals(" AND (x IN (:centreIds) OR x IS NULL) ", both.sql("x"));
    }

    @Test
    void aRecordTakesTheCentreItsPartsShare() {
        assertEquals("c1", CentreResolver.singleCentre(List.of("c1")));
        assertEquals("c1", CentreResolver.singleCentre(List.of("c1", "c1", "c1")));
    }

    @Test
    void aRecordSpanningCentresOrTouchingHeadOfficeTakesNone() {
        assertNull(CentreResolver.singleCentre(List.of("c1", "c2")));
        assertNull(CentreResolver.singleCentre(Arrays.asList("c1", null)));
        assertNull(CentreResolver.singleCentre(Arrays.asList(null, null)));
        assertNull(CentreResolver.singleCentre(List.of("c1", "")));
        assertNull(CentreResolver.singleCentre(List.of()));
        assertNull(CentreResolver.singleCentre(null));
    }

    @Test
    void getRoutesReadTheFilterFromTheQueryString() {
        try {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
            assertNull(CentreFilter.requestParam(), "no request");

            org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                    new org.springframework.web.context.request.ServletRequestAttributes(request));
            assertNull(CentreFilter.requestParam(), "no parameter: no filter");

            request.addParameter("sub_org_ids", "c1,NONE");
            request.addParameter("sub_org_ids", " c2 ");
            assertEquals(List.of("c1", "NONE", "c2"), CentreFilter.requestParam());
            assertTrue(CentreFilter.of(CentreFilter.requestParam()).includesNoCentre());
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
    }
}
