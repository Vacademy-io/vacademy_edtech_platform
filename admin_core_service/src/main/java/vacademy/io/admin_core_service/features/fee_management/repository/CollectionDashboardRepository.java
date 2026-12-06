package vacademy.io.admin_core_service.features.fee_management.repository;

import java.util.List;

public interface CollectionDashboardRepository {

    Object[] getCollectionSummary(String instituteId, String sessionId,
                                  boolean hasFeeTypes, List<String> feeTypeIds);

    List<Object[]> getClassWiseBreakdown(String instituteId, String sessionId,
                                         boolean hasFeeTypes, List<String> feeTypeIds);

    List<Object[]> getPaymentModeBreakdown(String instituteId, String sessionId,
                                            boolean hasFeeTypes, List<String> feeTypeIds);

    // The same three, narrowed to the bills of the given centres. An inactive filter adds
    // nothing to the SQL, so these then run exactly the queries above.

    Object[] getCollectionSummary(String instituteId, String sessionId,
                                  boolean hasFeeTypes, List<String> feeTypeIds, vacademy.io.admin_core_service.features.centre.service.CentreFilter centres);

    List<Object[]> getClassWiseBreakdown(String instituteId, String sessionId,
                                         boolean hasFeeTypes, List<String> feeTypeIds, vacademy.io.admin_core_service.features.centre.service.CentreFilter centres);

    List<Object[]> getPaymentModeBreakdown(String instituteId, String sessionId,
                                            boolean hasFeeTypes, List<String> feeTypeIds, vacademy.io.admin_core_service.features.centre.service.CentreFilter centres);

    /**
     * The summary figures per centre of the bill: rows of [sub_org_id (null = no centre),
     * projected, expected to date, collected, overdue]. They add up to the summary.
     */
    List<Object[]> getCentreWiseBreakdown(String instituteId, String sessionId,
                                          boolean hasFeeTypes, List<String> feeTypeIds, vacademy.io.admin_core_service.features.centre.service.CentreFilter centres);
}
