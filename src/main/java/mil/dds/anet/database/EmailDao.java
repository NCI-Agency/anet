package mil.dds.anet.database;

import java.time.Instant;
import java.util.List;
import mil.dds.anet.beans.AnetEmail;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.database.mappers.AnetEmailMapper;
import mil.dds.anet.database.mappers.MapperUtils;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.statement.Query;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
public class EmailDao extends AbstractDao {

  private final ObjectMapper mapper = MapperUtils.getDefaultMapper();

  public EmailDao(DatabaseHandler databaseHandler) {
    super(databaseHandler);
  }

  @Transactional
  public List<AnetEmail> getAll() {
    return getAll(Person.SYSTEM_USER, 0, 0).getList();
  }

  @Transactional
  public AnetBeanList<AnetEmail> getAll(Person user, int pageNum, int pageSize) {
    final Handle handle = getDbHandle();
    try {
      final StringBuilder sql =
          new StringBuilder("/* PendingEmailCheck */ SELECT * FROM \"pendingEmails\"");
      if (!Person.isSystemUser(user)) {
        sql.append(" WHERE \"tenantUuid\" = :tenantUuid");
        if (AuthUtils.isPlatformAdmin(user)) {
          sql.append(" OR \"tenantUuid\" IS NULL");
        }
      }
      sql.append(" ORDER BY \"createdAt\" ASC");
      sql.insert(0, "SELECT *, COUNT(*) OVER() AS \"totalCount\" FROM (");
      sql.append(") AS results");
      sql.append(" ORDER BY \"createdAt\" ASC");
      if (pageSize > 0) {
        sql.append(" OFFSET :offset LIMIT :limit");
      }
      final Query query = handle.createQuery(sql);
      if (!Person.isSystemUser(user)) {
        query.bind("tenantUuid", user.getCurrentTenantUuid());
      }
      if (pageSize > 0) {
        query.bind("offset", pageSize * pageNum).bind("limit", pageSize);
      }
      return new AnetBeanList<>(query, pageNum, pageSize, new AnetEmailMapper());
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void deletePendingEmails(List<Integer> processedEmails) {
    final Handle handle = getDbHandle();
    try {
      if (!processedEmails.isEmpty()) {
        final Integer[] emailIds = processedEmails.toArray(Integer[]::new);
        handle.createUpdate("/* PendingEmailDelete*/ DELETE FROM \"pendingEmails\""
            + " WHERE id = ANY( :emailIds )").bind("emailIds", emailIds).execute();
      }
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void createPendingEmail(AnetEmail email) {
    final String jobSpec = mapper.writeValueAsString(email);
    final Handle handle = getDbHandle();
    try {
      handle.createUpdate(
          "/* SendEmailAsync */ INSERT INTO \"pendingEmails\" (\"tenantUuid\", \"jobSpec\", \"createdAt\")"
              + " VALUES (:tenantUuid, :jobSpec, :createdAt)")
          .bind("tenantUuid", email.getTenantUuid()).bind("jobSpec", jobSpec)
          .bind("createdAt", DaoUtils.asLocalDateTime(Instant.now())).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void setErrorMessage(final int id, final String errorMessage) {
    final Handle handle = getDbHandle();
    try {
      handle
          .createUpdate("/* SetEmailErrorMessage */ UPDATE \"pendingEmails\""
              + " SET \"errorMessage\" = :errorMessage WHERE \"id\" = :id")
          .bind("errorMessage", errorMessage).bind("id", id).execute();
    } finally {
      closeDbHandle(handle);
    }
  }
}
