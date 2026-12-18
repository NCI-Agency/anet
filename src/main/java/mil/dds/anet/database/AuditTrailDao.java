package mil.dds.anet.database;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.AuditTrailSearchQuery;
import mil.dds.anet.database.mappers.AuditTrailMapper;
import mil.dds.anet.search.pg.PostgresqlAuditTrailSearcher;
import mil.dds.anet.utils.AnetAuditLogger;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.views.AbstractAnetBean;
import org.jdbi.v3.core.Handle;
import org.jsoup.nodes.Node;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AuditTrailDao extends AnetBaseDao<AuditTrail, AuditTrailSearchQuery> {

  private static final String[] fields = {"uuid", "updateType", "updateDescription",
      "updateDetails", "personUuid", "relatedObjectType", "relatedObjectUuid", "createdAt",
      "ownerTenantUuid", "actingTenantUuid"};
  public static final String TABLE_NAME = "auditTrail";
  public static final String AUDIT_TRAIL_FIELDS =
      DaoUtils.buildFieldAliases(TABLE_NAME, fields, true);

  public AuditTrailDao(DatabaseHandler databaseHandler) {
    super(databaseHandler);
  }

  @Transactional
  public String logCreate(Person p, String relatedObjectType, AbstractAnetBean o) {
    return getInsertedUuid(AuditTrail.getCreateInstance(p, relatedObjectType, o));
  }

  @Transactional
  public String logCreate(Person p, String relatedObjectType, AbstractAnetBean o,
      String updateDescription) {
    return getInsertedUuid(
        AuditTrail.getCreateInstance(p, relatedObjectType, o, updateDescription));
  }

  @Transactional
  public String logCreate(Person p, String relatedObjectType, AbstractAnetBean o,
      String updateDescription, Node updateDetails) {
    return getInsertedUuid(
        AuditTrail.getCreateInstance(p, relatedObjectType, o, updateDescription, updateDetails));
  }

  @Transactional
  public String logUpdate(Person p, Instant timestamp, String updateDescription) {
    return getInsertedUuid(AuditTrail.getUpdateInstance(p, timestamp, updateDescription));
  }

  @Transactional
  public String logUpdate(Person p, String relatedObjectType, AbstractAnetBean o) {
    return getInsertedUuid(AuditTrail.getUpdateInstance(p, relatedObjectType, o));
  }

  @Transactional
  public String logUpdate(Person p, String relatedObjectType, AbstractAnetBean o,
      String updateDescription) {
    return getInsertedUuid(
        AuditTrail.getUpdateInstance(p, relatedObjectType, o, updateDescription));
  }

  @Transactional
  public String logUpdate(Person p, Instant timestamp, String relatedObjectType, AbstractAnetBean o,
      String updateDescription) {
    return getInsertedUuid(
        AuditTrail.getUpdateInstance(p, timestamp, relatedObjectType, o, updateDescription));
  }

  @Transactional
  public String logUpdate(Person p, String relatedObjectType, AbstractAnetBean o,
      String updateDescription, Node updateDetails) {
    return getInsertedUuid(
        AuditTrail.getUpdateInstance(p, relatedObjectType, o, updateDescription, updateDetails));
  }

  @Transactional
  public String logUpdate(Person p, Instant timestamp, String relatedObjectType, AbstractAnetBean o,
      String updateDescription, Node updateDetails) {
    return getInsertedUuid(AuditTrail.getUpdateInstance(p, timestamp, relatedObjectType, o,
        updateDescription, updateDetails));
  }

  /**
   * Log a change to something a tenant has on a record that may belong to another tenant, such as
   * its approval rules; the change belongs to the history of the former (TP-16).
   */
  @Transactional
  public String logUpdateForTenant(Person p, String ownerTenantUuid, String relatedObjectType,
      AbstractAnetBean o, String updateDescription, Node updateDetails) {
    final AuditTrail auditTrail =
        AuditTrail.getUpdateInstance(p, relatedObjectType, o, updateDescription, updateDetails);
    auditTrail.setOwnerTenantUuid(ownerTenantUuid);
    return getInsertedUuid(auditTrail);
  }

  @Transactional
  public String logDelete(Person p, String relatedObjectType, AbstractAnetBean o) {
    return getInsertedUuid(AuditTrail.getDeleteInstance(p, relatedObjectType, o));
  }

  @Transactional
  public String logDelete(Person p, String relatedObjectType, AbstractAnetBean o,
      String updateDescription) {
    return getInsertedUuid(
        AuditTrail.getDeleteInstance(p, relatedObjectType, o, updateDescription));
  }

  @Transactional
  public String logDelete(Person p, String relatedObjectType, AbstractAnetBean o,
      String updateDescription, Node updateDetails) {
    return getInsertedUuid(
        AuditTrail.getDeleteInstance(p, relatedObjectType, o, updateDescription, updateDetails));
  }

  /**
   * Log the creation of an entity by a service acting for a tenant rather than a person, such as a
   * MART import into its receiving tenant.
   */
  @Transactional
  public String logServiceCreate(String actingTenantUuid, String relatedObjectType,
      AbstractAnetBean o, String updateDescription, Node updateDetails) {
    final AuditTrail auditTrail =
        AuditTrail.getCreateInstance(null, relatedObjectType, o, updateDescription, updateDetails);
    auditTrail.setActingTenantUuid(actingTenantUuid);
    return getInsertedUuid(auditTrail);
  }

  private String getInsertedUuid(AuditTrail auditTrail) {
    return DaoUtils.getUuid(insert(auditTrail));
  }

  @Override
  public AuditTrail getByUuid(String uuid) {
    return getByIds(Arrays.asList(uuid)).get(0);
  }

  class SelfIdBatcher extends IdBatcher<AuditTrail> {
    private static final String SQL = "/* batch.getAuditTrailByUuids */ SELECT "
        + AUDIT_TRAIL_FIELDS + " FROM \"" + TABLE_NAME + "\" WHERE uuid IN ( <uuids> )";

    public SelfIdBatcher() {
      super(AuditTrailDao.this.databaseHandler, SQL, "uuids", new AuditTrailMapper());
    }
  }

  @Override
  public List<AuditTrail> getByIds(List<String> uuids) {
    return new SelfIdBatcher().getByIds(uuids);
  }

  @Override
  public AuditTrail insertInternal(AuditTrail auditTrail) {
    // Fix the entity's owner at the time of the action; only when the entity no longer exists
    // (e.g. after a delete), take the owner the caller had
    if (auditTrail.getOwnerTenantUuid() == null) {
      final String ownerTenantUuid =
          getOwnerTenantUuid(auditTrail.getRelatedObjectType(), auditTrail.getRelatedObjectUuid());
      auditTrail.setOwnerTenantUuid(
          ownerTenantUuid != null ? ownerTenantUuid : auditTrail.getFallbackOwnerTenantUuid());
    }
    final Handle handle = getDbHandle();
    try {
      handle
          .createUpdate("INSERT INTO \"" + TABLE_NAME + "\" "
              + "(uuid, \"updateType\", \"updateDescription\", \"updateDetails\", \"personUuid\", "
              + "\"relatedObjectType\", \"relatedObjectUuid\", \"createdAt\", \"ownerTenantUuid\", "
              + "\"actingTenantUuid\") VALUES "
              + "(:uuid, :updateType, :updateDescription, :updateDetails, :objectUuid, "
              + ":relatedObjectType, :relatedObjectUuid, :createdAt, :ownerTenantUuid, "
              + ":actingTenantUuid)")
          .bindBean(auditTrail).bind("updateType", DaoUtils.getEnumId(auditTrail.getUpdateType()))
          .bind("createdAt", DaoUtils.asLocalDateTime(auditTrail.getCreatedAt())).execute();

      AnetAuditLogger.log(auditTrail);

      return auditTrail;
    } finally {
      closeDbHandle(handle);
    }
  }

  // How the owning tenant of each kind of entity with history is found; a position follows its
  // organization, a subscription its subscriber position and a saved search the person who saved
  // it. Other entities, such as tenants and event types, are ownerless.
  private static final Map<String, String> OWNER_TENANT_SQL = Map.ofEntries(
      ownedBy(OrganizationDao.TABLE_NAME), ownedBy(PersonDao.TABLE_NAME),
      ownedBy(ReportDao.TABLE_NAME), ownedBy(LocationDao.TABLE_NAME), ownedBy(TaskDao.TABLE_NAME),
      ownedBy(AuthorizationGroupDao.TABLE_NAME), ownedBy(EventDao.TABLE_NAME),
      ownedBy(EventSeriesDao.TABLE_NAME), ownedBy(AttachmentDao.TABLE_NAME),
      ownedBy(NoteDao.TABLE_NAME), ownedBy(AssessmentDao.TABLE_NAME),
      Map.entry(AccessTokenDao.TABLE_NAME,
          "SELECT \"ownerTenantUuid\" FROM \"accessTokens\" WHERE uuid = :uuid"),
      Map.entry(PositionDao.TABLE_NAME,
          "SELECT o.\"ownerTenantUuid\" FROM positions p"
              + " JOIN organizations o ON o.uuid = p.\"organizationUuid\" WHERE p.uuid = :uuid"),
      Map.entry(SubscriptionDao.TABLE_NAME,
          "SELECT o.\"ownerTenantUuid\" FROM subscriptions s"
              + " JOIN positions p ON p.uuid = s.\"subscriberUuid\""
              + " JOIN organizations o ON o.uuid = p.\"organizationUuid\" WHERE s.uuid = :uuid"),
      Map.entry(SavedSearchDao.TABLE_NAME, "SELECT p.\"ownerTenantUuid\" FROM \"savedSearches\" s"
          + " JOIN people p ON p.uuid = s.\"ownerUuid\" WHERE s.uuid = :uuid"));

  private static Map.Entry<String, String> ownedBy(String tableName) {
    return Map.entry(tableName,
        "SELECT \"ownerTenantUuid\" FROM \"" + tableName + "\" WHERE uuid = :uuid");
  }

  /**
   * Look up the current owner within the running transaction, so that a change made earlier in it,
   * such as a transfer, is seen.
   *
   * @return the owning tenant of the entity, or null when it has none or no longer exists
   */
  private String getOwnerTenantUuid(String relatedObjectType, String relatedObjectUuid) {
    final String sql = relatedObjectType == null ? null : OWNER_TENANT_SQL.get(relatedObjectType);
    if (sql == null || relatedObjectUuid == null) {
      return null;
    }
    final Handle handle = getDbHandle();
    try {
      return handle.createQuery("/* getAuditTrailOwnerTenant */ " + sql)
          .bind("uuid", relatedObjectUuid).mapTo(String.class).findOne().orElse(null);
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public int updateInternal(AuditTrail obj) {
    throw new UnsupportedOperationException();
  }

  @Override
  public AnetBeanList<AuditTrail> search(AuditTrailSearchQuery query) {
    return new PostgresqlAuditTrailSearcher(databaseHandler).runSearch(query);
  }

}
