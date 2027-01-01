package vacademy.io.admin_core_service.features.faculty.dto;

import java.sql.Timestamp;

/** One SUB_ORG-linked access row, read straight from the database (never a cached entity). */
public interface SubOrgAccessRow {
    String getUserId();

    String getSubOrgId();

    String getStatus();

    String getUserType();

    String getTypeId();

    String getName();

    Timestamp getCreatedAt();
}
