package mil.dds.anet.database;

import graphql.GraphQLContext;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.beans.CustomSensitiveInformation;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.search.AbstractSearchQuery;
import mil.dds.anet.database.mappers.CustomSensitiveInformationMapper;
import mil.dds.anet.utils.AnetAuditLogger;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.FkDataLoaderKey;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.ForeignKeyFetcher;
import org.jdbi.v3.core.Handle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;

@Component
public class CustomSensitiveInformationDao
    extends AnetBaseDao<CustomSensitiveInformation, AbstractSearchQuery<?>> {

  public static final String TABLE_NAME = "customSensitiveInformation";
  public static final String AUTHORS_TABLE_NAME = "customSensitiveInformationAuthors";

  public CustomSensitiveInformationDao(DatabaseHandler databaseHandler) {
    super(databaseHandler);
  }

  @Override
  public CustomSensitiveInformation getByUuid(String uuid) {
    return getByIds(Arrays.asList(uuid)).get(0);
  }

  class SelfIdBatcher extends IdBatcher<CustomSensitiveInformation> {
    private static final String SQL = "/* batch.getCustomSensitiveInformationByUuids */ "
        + "SELECT * FROM \"customSensitiveInformation\" WHERE uuid IN ( <uuids> )";

    public SelfIdBatcher() {
      super(CustomSensitiveInformationDao.this.databaseHandler, SQL, "uuids",
          new CustomSensitiveInformationMapper());
    }
  }

  @Override
  public List<CustomSensitiveInformation> getByIds(List<String> uuids) {
    return new SelfIdBatcher().getByIds(uuids);
  }

  @Override
  public CustomSensitiveInformation insertInternal(CustomSensitiveInformation csi) {
    final Handle handle = getDbHandle();
    try {
      handle.createUpdate("/* insertCustomSensitiveInformation */ "
          + "INSERT INTO \"customSensitiveInformation\" (uuid, \"customFieldName\", "
          + "\"customFieldValue\", \"relatedObjectType\", \"relatedObjectUuid\", \"createdAt\", "
          + "\"updatedAt\") VALUES (:uuid, :customFieldName, :customFieldValue, "
          + ":relatedObjectType, :relatedObjectUuid, :createdAt, :updatedAt)"
          + " ON CONFLICT (\"customFieldName\", \"relatedObjectType\", \"relatedObjectUuid\") DO UPDATE "
          + " SET \"customFieldValue\" = :customFieldValue, \"updatedAt\" = :updatedAt")
          .bindBean(csi).bind("createdAt", DaoUtils.asLocalDateTime(csi.getCreatedAt()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(csi.getUpdatedAt())).execute();
      return csi;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public int updateInternal(CustomSensitiveInformation csi) {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createUpdate("/* updateCustomSensitiveInformation */ "
              + "UPDATE \"customSensitiveInformation\" SET \"customFieldName\" = :customFieldName, "
              + "\"customFieldValue\" = :customFieldValue, "
              + "\"relatedObjectType\" = :relatedObjectType, "
              + "\"relatedObjectUuid\" = :relatedObjectUuid, \"updatedAt\" = :updatedAt "
              + "WHERE uuid = :uuid")
          .bindBean(csi).bind("updatedAt", DaoUtils.asLocalDateTime(csi.getUpdatedAt())).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int deleteFor(String relatedObjectUuid) {
    final Handle handle = getDbHandle();
    try {
      return handle.execute(
          "/* deleteCustomSensitiveInformation */ "
              + "DELETE FROM \"customSensitiveInformation\" WHERE \"relatedObjectUuid\" = ?",
          relatedObjectUuid);
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<CustomSensitiveInformation>> getCustomSensitiveInformationForRelatedObject(
      GraphQLContext context, String relatedObjectUuid) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Set<String> authorizationGroupUuids = DaoUtils.getAuthorizationGroupUuids(user);
    return new ForeignKeyFetcher<CustomSensitiveInformation>()
        .load(context, FkDataLoaderKey.RELATED_OBJECT_CUSTOM_SENSITIVE_INFORMATION,
            relatedObjectUuid)
        .thenApply(csiList -> csiList.stream().filter(
            csi -> hasCustomSensitiveInformationAuthorization(user, authorizationGroupUuids, csi))
            .toList());
  }

  class SensitiveInformationBatcher extends ForeignKeyBatcher<CustomSensitiveInformation> {
    private static final String SQL = "/* batch.getCustomSensitiveInformationForRelatedObject */ "
        + "SELECT * FROM \"customSensitiveInformation\" "
        + "WHERE \"customSensitiveInformation\".\"relatedObjectUuid\" IN ( <foreignKeys> ) "
        + "ORDER BY \"customSensitiveInformation\".\"customFieldName\"";

    public SensitiveInformationBatcher() {
      super(CustomSensitiveInformationDao.this.databaseHandler, SQL, "foreignKeys",
          new CustomSensitiveInformationMapper(), "relatedObjectUuid");
    }
  }

  public List<List<CustomSensitiveInformation>> getCustomSensitiveInformation(
      List<String> foreignKeys) {
    return new SensitiveInformationBatcher().getByForeignKeys(foreignKeys);
  }

  public void insertOrUpdateCustomSensitiveInformation(final Person user,
      final Set<String> userAuthorizationGroupUuids, final String relatedObjectType,
      final String relatedObjectUuid, String customSensitiveInformationDictKey,
      final List<CustomSensitiveInformation> customSensitiveInformation) {
    if (!Utils.isEmptyOrNull(customSensitiveInformation)) {
      for (final CustomSensitiveInformation csi : customSensitiveInformation) {
        final boolean isInsert = DaoUtils.getUuid(csi) == null;
        try {
          // Sanitize JSON
          csi.setCustomFieldValue(Utils.sanitizeJson(customSensitiveInformationDictKey,
              csi.getCustomFieldValue(), false));
          // Set relatedObject ourselves (ignore what was passed by the client)
          csi.setRelatedObjectType(relatedObjectType);
          csi.setRelatedObjectUuid(relatedObjectUuid);
          if (isInsert) {
            checkAndInsert(user, userAuthorizationGroupUuids, relatedObjectType, relatedObjectUuid,
                csi);
          } else {
            checkAndUpdate(user, userAuthorizationGroupUuids, relatedObjectType, relatedObjectUuid,
                csi);
          }
        } catch (JacksonException e) {
          // Audit and ignore
          AnetAuditLogger.log(AuditTrail.getInstance(Instant.now(), null,
              String.format("user tried to %s row with invalid JSON, refused",
                  isInsert ? "insert" : "update"),
              null, user, TABLE_NAME, csi));
          csi.setCustomFieldValue(null);
        }
      }
    }
  }

  @SuppressWarnings("lgtm[java/unused-parameter]") // match the signature of checkAndUpdate
  private void checkAndInsert(final Person user, final Set<String> userAuthorizationGroupUuids,
      final String relatedObjectType, final String relatedObjectUuid,
      final CustomSensitiveInformation csi) {
    if (!hasCustomSensitiveInformationAuthorization(user, userAuthorizationGroupUuids, csi)) {
      // Audit and ignore
      AnetAuditLogger.log(AuditTrail.getInstance(Instant.now(), null,
          "user tried to insert row which they don't have access to, refused", null, user,
          TABLE_NAME, csi));
    } else {
      // Insert and audit; TP-33: the writer is recorded as author of the value
      insert(csi);
      addAuthor(csi, user);
      AnetAuditLogger.log(AuditTrail.getCreateInstance(user, TABLE_NAME, csi, null,
          Utils.getLinkedToDetails(csi.getRelatedObjectType(), csi.getRelatedObjectUuid())));
    }
  }

  private void checkAndUpdate(final Person user, final Set<String> userAuthorizationGroupUuids,
      final String relatedObjectType, final String relatedObjectUuid,
      final CustomSensitiveInformation csi) {
    // Retrieve existing and check
    final CustomSensitiveInformation existingCsi = getByUuid(csi.getUuid());
    if (existingCsi == null) {
      // Audit and ignore
      AnetAuditLogger.log(AuditTrail.getInstance(Instant.now(), null,
          "user tried to update non-existing row, refused", null, user, TABLE_NAME, csi));
    } else if (!existingCsi.getCustomFieldName().equals(csi.getCustomFieldName())) {
      // Audit and ignore
      AnetAuditLogger
          .log(
              AuditTrail.getInstance(Instant.now(), null,
                  "user tried to update row with a different customFieldName, refused",
                  Utils.getTextDetails(String.format("from %s to %s",
                      existingCsi.getCustomFieldName(), csi.getCustomFieldName())),
                  user, TABLE_NAME, existingCsi));
    } else if (!existingCsi.getRelatedObjectType().equals(relatedObjectType)
        || !existingCsi.getRelatedObjectUuid().equals(relatedObjectUuid)) {
      // Audit and ignore
      AnetAuditLogger.log(AuditTrail.getInstance(Instant.now(), null,
          "user tried to update row with a different relatedObject, refused",
          Utils.getFromToDetails(existingCsi.getRelatedObjectType(),
              existingCsi.getRelatedObjectUuid(), csi.getRelatedObjectType(),
              csi.getRelatedObjectUuid()),
          user, TABLE_NAME, existingCsi));
    } else if (!hasCustomSensitiveInformationAuthorization(user, userAuthorizationGroupUuids,
        csi)) {
      // Audit and ignore
      AnetAuditLogger.log(AuditTrail.getInstance(Instant.now(), null,
          "user tried to update row which they don't have access to, refused", null, user,
          TABLE_NAME, csi));
    } else {
      // Update and audit; TP-33: the writer is recorded as author of the value
      update(csi);
      addAuthor(csi, user);
      AnetAuditLogger.log(AuditTrail.getUpdateInstance(user, TABLE_NAME, csi, null,
          Utils.getLinkedToDetails(csi.getRelatedObjectType(), csi.getRelatedObjectUuid())));
    }
  }

  /**
   * TP-33: a user may access a custom sensitive field when they can read the record (for reports;
   * other records are readable by all), and in addition are a recorded author of its value, or a
   * member of one of the field's communities (from the dictionary) that belongs to the record's
   * tenant. Administrator status, counterparts and report authorship do not suffice. A field
   * without communities in the dictionary is not protected.
   */
  @Transactional
  public boolean hasCustomSensitiveInformationAuthorization(final Person user,
      final Set<String> userAuthorizationGroupUuids, final CustomSensitiveInformation csi) {
    // Note that system user means this is called through e.g. a worker or a merge function
    if (Person.isSystemUser(user)) {
      return true;
    }
    if (DaoUtils.getUuid(user) == null) {
      return false;
    }
    if (ReportDao.TABLE_NAME.equals(csi.getRelatedObjectType())
        && engine().getReportDao().getByUuid(csi.getRelatedObjectUuid(), user) == null) {
      // Never without the report itself
      return false;
    }

    final String ownerTenantUuid =
        getRecordOwnerTenantUuid(csi.getRelatedObjectType(), csi.getRelatedObjectUuid());
    if (PersonDao.TABLE_NAME.equals(csi.getRelatedObjectType()) && ownerTenantUuid != null
        && !AuthUtils.isInActingTenant(user, ownerTenantUuid)) {
      // TP-52: that of a person is always restricted to the tenant that owns them
      return false;
    }

    // Check against the dictionary whether the field is protected at all
    final List<String> authorizationGroupUuids =
        getAuthorizationGroupUuids(csi.getRelatedObjectType(), csi.getCustomFieldName());
    if (authorizationGroupUuids == null) {
      // Not defined in dictionary: anyone can access!
      return true;
    }

    if (isAuthor(csi, user)) {
      return true;
    }

    // Check against the protection communities of the record's own tenant
    final List<String> protectionCommunityUuids = engine().getAuthorizationGroupDao()
        .getByIds(authorizationGroupUuids).stream().filter(ag -> ag != null
            && ownerTenantUuid != null && ownerTenantUuid.equals(ag.getOwnerTenantUuid()))
        .map(DaoUtils::getUuid).toList();
    return DaoUtils.isInAuthorizationGroup(userAuthorizationGroupUuids, protectionCommunityUuids);
  }

  private static final Set<String> OWNER_TENANT_TABLES = Set.of(PersonDao.TABLE_NAME,
      OrganizationDao.TABLE_NAME, LocationDao.TABLE_NAME, TaskDao.TABLE_NAME, ReportDao.TABLE_NAME);

  /**
   * @return the owning tenant of the record, read within the current transaction: the record may
   *         have been created in the same request, so it is not visible to the data loaders yet
   */
  private String getRecordOwnerTenantUuid(final String relatedObjectType,
      final String relatedObjectUuid) {
    final String sql;
    if (PositionDao.TABLE_NAME.equals(relatedObjectType)) {
      sql = "SELECT o.\"ownerTenantUuid\" FROM positions p"
          + " JOIN organizations o ON o.uuid = p.\"organizationUuid\" WHERE p.uuid = :uuid";
    } else if (OWNER_TENANT_TABLES.contains(relatedObjectType)) {
      sql = "SELECT \"ownerTenantUuid\" FROM \"" + relatedObjectType + "\" WHERE uuid = :uuid";
    } else {
      return TenantUtils.getOwnerTenantUuid(relatedObjectType, relatedObjectUuid);
    }
    final Handle handle = getDbHandle();
    try {
      return handle.createQuery("/* customSensitiveInformationOwnerTenant */ " + sql)
          .bind("uuid", relatedObjectUuid).mapTo(String.class).findOne().orElse(null);
    } finally {
      closeDbHandle(handle);
    }
  }

  private boolean isAuthor(final CustomSensitiveInformation csi, final Person user) {
    if (DaoUtils.getUuid(csi) == null) {
      return false;
    }
    final Handle handle = getDbHandle();
    try {
      return handle
          .createQuery("/* isCustomSensitiveInformationAuthor */ SELECT COUNT(*) FROM \""
              + AUTHORS_TABLE_NAME + "\" WHERE \"customSensitiveInformationUuid\" = :csiUuid"
              + " AND \"personUuid\" = :personUuid")
          .bind("csiUuid", DaoUtils.getUuid(csi)).bind("personUuid", DaoUtils.getUuid(user))
          .mapTo(Integer.class).one() > 0;
    } finally {
      closeDbHandle(handle);
    }
  }

  private void addAuthor(final CustomSensitiveInformation csi, final Person user) {
    if (DaoUtils.getUuid(user) == null || Person.isSystemUser(user)) {
      return;
    }
    final Handle handle = getDbHandle();
    try {
      handle
          .createUpdate("/* addCustomSensitiveInformationAuthor */ INSERT INTO \""
              + AUTHORS_TABLE_NAME + "\" (\"customSensitiveInformationUuid\", \"personUuid\")"
              + " VALUES (:csiUuid, :personUuid) ON CONFLICT DO NOTHING")
          .bind("csiUuid", DaoUtils.getUuid(csi)).bind("personUuid", DaoUtils.getUuid(user))
          .execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @SuppressWarnings("unchecked")
  private List<String> getAuthorizationGroupUuids(final String tableName, final String fieldName) {
    final String keyPath =
        String.format("fields.%1$s.customSensitiveInformation.%2$s.authorizationGroupUuids",
            getObjectType(tableName), fieldName);
    return (List<String>) dict().getDictionaryEntry(keyPath);
  }

  private String getObjectType(final String tableName) {
    switch (tableName) {
      case LocationDao.TABLE_NAME:
        return "location";
      case OrganizationDao.TABLE_NAME:
        return "organization";
      case PersonDao.TABLE_NAME:
        return "person";
      case PositionDao.TABLE_NAME:
        return "position";
      case ReportDao.TABLE_NAME:
        return "report";
      case TaskDao.TABLE_NAME:
        return "task";
      default:
        return null;
    }
  }

}
