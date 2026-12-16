package mil.dds.anet.database.mappers;

import java.sql.ResultSet;
import java.sql.SQLException;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.utils.Utils;
import org.jdbi.v3.core.mapper.RowMapper;
import org.jdbi.v3.core.statement.StatementContext;

public class TenantMapper implements RowMapper<Tenant> {
  @Override
  public Tenant map(ResultSet rs, StatementContext ctx) throws SQLException {
    final Tenant t = new Tenant();
    MapperUtils.setCommonBeanFields(t, rs, "tenants");
    t.setName(rs.getString("tenants_name"));
    t.setStatus(MapperUtils.getEnumIdx(rs, "tenants_status", WithStatus.Status.class));
    t.setEmailAddresses(Utils.splitEmailAddresses(rs.getString("tenants_emailAddresses")));
    t.setDefaultApprovalOrganizationUuid(rs.getString("tenants_defaultApprovalOrganizationUuid"));
    return t;
  }

}
