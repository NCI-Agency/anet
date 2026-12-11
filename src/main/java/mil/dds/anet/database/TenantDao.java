package mil.dds.anet.database;

import static org.jdbi.v3.sqlobject.customizer.BindList.EmptyHandling.NULL_STRING;

import graphql.GraphQLContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.beans.AttachmentDetachment;
import mil.dds.anet.beans.MembershipMovePreview;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.search.AbstractSearchQuery;
import mil.dds.anet.database.cache.PersonCache;
import mil.dds.anet.database.mappers.PersonMapper;
import mil.dds.anet.database.mappers.PositionMapper;
import mil.dds.anet.database.mappers.TenantMapper;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.FkDataLoaderKey;
import mil.dds.anet.utils.ResponseUtils;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.ForeignKeyFetcher;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.statement.UnableToExecuteStatementException;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.customizer.BindList;
import org.jdbi.v3.sqlobject.statement.SqlBatch;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TenantDao extends AnetBaseDao<Tenant, AbstractSearchQuery<?>> {
  public static final String[] fields =
      {"uuid", "name", "status", "emailAddresses", "createdAt", "updatedAt"};
  public static final String TABLE_NAME = "tenants";
  public static final String TENANT_FIELDS = DaoUtils.buildFieldAliases(TABLE_NAME, fields, true)
      + ", (SELECT \"organizationUuid\" FROM \"tenantDefaultApprovalOrganizations\""
      + " WHERE \"tenantUuid\" = " + TABLE_NAME + ".uuid)"
      + " AS \"tenants_defaultApprovalOrganizationUuid\"";

  private static final String DUPLICATE_TENANT_NAME = "Duplicate tenant name";

  private final PersonCache personCache;

  protected TenantDao(DatabaseHandler databaseHandler, PersonCache personCache) {
    super(databaseHandler);
    this.personCache = personCache;
  }

  @Override
  public Tenant getByUuid(String uuid) {
    return getByIds(Arrays.asList(uuid)).getFirst();
  }

  class SelfIdBatcher extends IdBatcher<Tenant> {
    private static final String SQL = "/* batch.getTenantsByUuids */ SELECT " + TENANT_FIELDS
        + " FROM " + TABLE_NAME + " WHERE uuid IN ( <uuids> )";

    public SelfIdBatcher() {
      super(TenantDao.this.databaseHandler, SQL, "uuids", new TenantMapper());
    }
  }

  @Override
  public List<Tenant> getByIds(List<String> uuids) {
    return new SelfIdBatcher().getByIds(uuids);
  }

  @Transactional
  public List<Tenant> getAll() {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createQuery(
              "/* getTenants */ SELECT " + TENANT_FIELDS + " FROM " + TABLE_NAME + " ORDER BY name")
          .map(new TenantMapper()).list();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public List<Tenant> getByName(String name) {
    final Handle handle = getDbHandle();
    try {
      return handle.createQuery("/* getTenantsByName */ SELECT " + TENANT_FIELDS + " FROM "
          + TABLE_NAME + " WHERE name = :name").bind("name", name).map(new TenantMapper()).list();
    } finally {
      closeDbHandle(handle);
    }
  }

  public interface TenantBatch {
    @SqlBatch("/* insertTenantPeople */ UPDATE people SET \"ownerTenantUuid\" = :tenantUuid"
        + " WHERE uuid IN ( <personUuids> ) AND \"user\" IS TRUE")
    void insertTenantPeople(@Bind("tenantUuid") String tenantUuid,
        @BindList(value = "personUuids", onEmpty = NULL_STRING) List<String> personUuids);

    // A user's membership tenant is their owner; without a membership they have no owner
    @SqlUpdate("/* updateMemberOfTenant */ UPDATE people SET \"ownerTenantUuid\" = :tenantUuid"
        + " WHERE uuid = :personUuid AND \"user\" IS TRUE")
    void updateMemberOfTenant(@Bind("personUuid") String personUuid,
        @Bind("tenantUuid") String tenantUuid);

    @SqlUpdate("DELETE FROM \"tenantAccessRequests\" "
        + "WHERE \"tenantUuid\" = :tenantUuid AND \"personUuid\" = :personUuid")
    void removeAccessRequestFromTenant(@Bind("personUuid") String personUuid,
        @Bind("tenantUuid") String tenantUuid);

    @SqlUpdate("DELETE FROM \"tenantAccessRequests\" WHERE \"personUuid\" = :personUuid")
    void removeAccessRequests(@Bind("personUuid") String personUuid);

    // TP-50: only a platform administrator moves a person who is not a user to another tenant
    @SqlUpdate("UPDATE people SET \"ownerTenantUuid\" = :tenantUuid WHERE uuid = :personUuid")
    void updateOwnerTenant(@Bind("personUuid") String personUuid,
        @Bind("tenantUuid") String tenantUuid);
  }

  private static void updateDefaultApprovalOrganization(Handle handle, Tenant t) {
    handle
        .createUpdate("/* deleteTenantDefaultApprovalOrganization */ DELETE FROM"
            + " \"tenantDefaultApprovalOrganizations\" WHERE \"tenantUuid\" = :tenantUuid")
        .bind("tenantUuid", t.getUuid()).execute();
    if (t.getDefaultApprovalOrganizationUuid() != null) {
      handle
          .createUpdate("/* insertTenantDefaultApprovalOrganization */ INSERT INTO"
              + " \"tenantDefaultApprovalOrganizations\" (\"tenantUuid\", \"organizationUuid\")"
              + " VALUES (:tenantUuid, :organizationUuid)")
          .bind("tenantUuid", t.getUuid())
          .bind("organizationUuid", t.getDefaultApprovalOrganizationUuid()).execute();
    }
  }

  @Override
  public Tenant insertInternal(Tenant t) {
    final Handle handle = getDbHandle();
    try {
      handle
          .createUpdate("/* insertTenant */ INSERT INTO " + TABLE_NAME
              + " (uuid, name, status, \"emailAddresses\", \"createdAt\", \"updatedAt\")"
              + " VALUES (:uuid, :name, :status, :emailAddresses, :createdAt, :updatedAt)")
          .bindBean(t).bind("status", DaoUtils.getEnumId(t.getStatus()))
          .bind("emailAddresses", Utils.joinEmailAddresses(t.getEmailAddresses()))
          .bind("createdAt", DaoUtils.asLocalDateTime(t.getCreatedAt()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(t.getUpdatedAt())).execute();
      updateDefaultApprovalOrganization(handle, t);
      final TenantBatch tb = handle.attach(TenantBatch.class);
      if (t.getMembers() != null) {
        tb.insertTenantPeople(t.getUuid(), t.getMembers().stream().map(Person::getUuid).toList());
      }
      return t;
    } catch (UnableToExecuteStatementException e) {
      throw ResponseUtils.handleSqlException(e, DUPLICATE_TENANT_NAME);
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public int updateInternal(Tenant t) {
    final Handle handle = getDbHandle();
    try {
      final int numRows = handle
          .createUpdate("/* updateTenant */ UPDATE " + TABLE_NAME + " SET name = :name,"
              + " status = :status, \"emailAddresses\" = :emailAddresses,"
              + " \"updatedAt\" = :updatedAt WHERE uuid = :uuid")
          .bindBean(t).bind("status", DaoUtils.getEnumId(t.getStatus()))
          .bind("emailAddresses", Utils.joinEmailAddresses(t.getEmailAddresses()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(t.getUpdatedAt())).execute();
      if (numRows > 0) {
        updateDefaultApprovalOrganization(handle, t);
      }
      return numRows;
    } catch (UnableToExecuteStatementException e) {
      throw ResponseUtils.handleSqlException(e, DUPLICATE_TENANT_NAME);
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<Tenant>> getTenantAccessRequestsForPerson(GraphQLContext context,
      String personUuid) {
    return new ForeignKeyFetcher<Tenant>().load(context,
        FkDataLoaderKey.TENANT_ACCESS_REQUESTS_FOR_PERSON, personUuid);
  }

  class TenantAccessRequestsForPersonBatcher extends ForeignKeyBatcher<Tenant> {
    private static final String SQL =
        "/* batch.getTenantAccessRequestsForPerson */ SELECT \"tenantAccessRequests\".\"personUuid\", "
            + TENANT_FIELDS + " FROM \"tenantAccessRequests\" INNER JOIN " + TABLE_NAME
            + " ON tenants.uuid = \"tenantAccessRequests\".\"tenantUuid\""
            + " WHERE \"tenantAccessRequests\".\"personUuid\" IN ( <foreignKeys> )"
            + " ORDER BY tenants.name";

    public TenantAccessRequestsForPersonBatcher() {
      super(TenantDao.this.databaseHandler, SQL, "foreignKeys", new TenantMapper(), "personUuid");
    }
  }

  public List<List<Tenant>> getTenantAccessRequestsForPerson(List<String> foreignKeys) {
    return new TenantAccessRequestsForPersonBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<Tenant>> getTenantsForReport(GraphQLContext context,
      String reportUuid) {
    return new ForeignKeyFetcher<Tenant>().load(context, FkDataLoaderKey.TENANT_REPORT, reportUuid);
  }

  class TenantsForReportBatcher extends ForeignKeyBatcher<Tenant> {
    private static final String SQL =
        "/* batch.getTenantsForReport */ SELECT \"reportTenants\".\"reportUuid\", " + TENANT_FIELDS
            + " FROM \"reportTenants\" INNER JOIN " + TABLE_NAME
            + " ON tenants.uuid = \"reportTenants\".\"tenantUuid\" "
            + " WHERE \"reportTenants\".\"reportUuid\" IN ( <foreignKeys> )"
            + " ORDER BY tenants.name";

    public TenantsForReportBatcher() {
      super(TenantDao.this.databaseHandler, SQL, "foreignKeys", new TenantMapper(), "reportUuid");
    }
  }

  public List<List<Tenant>> getTenantsForReport(List<String> foreignKeys) {
    return new TenantsForReportBatcher().getByForeignKeys(foreignKeys);
  }

  class AccessRequestsBatcher extends ForeignKeyBatcher<Person> {
    private static final String SQL =
        "/* batch.getAccessRequestsForTenant */ SELECT \"tenantAccessRequests\".\"tenantUuid\", "
            + PersonDao.PERSON_FIELDS + " FROM \"tenantAccessRequests\" "
            + "INNER JOIN people ON people.uuid = \"tenantAccessRequests\".\"personUuid\" "
            + "WHERE \"tenantAccessRequests\".\"tenantUuid\" IN ( <foreignKeys> ) "
            + "ORDER BY people.\"familyName\", people.\"givenName\", people.uuid";

    public AccessRequestsBatcher() {
      super(TenantDao.this.databaseHandler, SQL, "foreignKeys", new PersonMapper(), "tenantUuid");
    }
  }

  public List<List<Person>> getAccessRequests(List<String> foreignKeys) {
    return new AccessRequestsBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<Person>> getAccessRequestsForTenant(GraphQLContext context,
      String tenantUuid) {
    return new ForeignKeyFetcher<Person>().load(context,
        FkDataLoaderKey.TENANT_ACCESS_REQUESTS_FOR_TENANT, tenantUuid);
  }

  @Transactional
  public void removeAccessRequestFromTenant(Person p, Tenant t) {
    final Handle handle = getDbHandle();
    try {
      final TenantBatch tb = handle.attach(TenantBatch.class);
      tb.removeAccessRequestFromTenant(p.getUuid(), t.getUuid());
    } finally {
      closeDbHandle(handle);
    }
  }

  class MembersBatcher extends ForeignKeyBatcher<Person> {
    private static final String SQL =
        "/* batch.getMembersForTenant */ SELECT " + PersonDao.PERSON_FIELDS + " FROM people "
            + "WHERE people.\"user\" IS TRUE AND people.\"ownerTenantUuid\" IN ( <foreignKeys> ) "
            + "ORDER BY people.\"familyName\", people.\"givenName\", people.uuid";

    public MembersBatcher() {
      super(TenantDao.this.databaseHandler, SQL, "foreignKeys", new PersonMapper(),
          "people_ownerTenantUuid");
    }
  }

  public List<List<Person>> getMembers(List<String> foreignKeys) {
    return new MembersBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<Person>> getMembersForTenant(GraphQLContext context,
      String tenantUuid) {
    return new ForeignKeyFetcher<Person>().load(context, FkDataLoaderKey.TENANT_MEMBERS,
        tenantUuid);
  }

  @Transactional
  public void addMemberToTenant(Person p, Tenant t) {
    final Handle handle = getDbHandle();
    try {
      final TenantBatch tb = handle.attach(TenantBatch.class);
      tb.updateMemberOfTenant(p.getUuid(), t.getUuid());
      // Evict the person from the domain users cache
      personCache.evictFromCacheByPersonUuid(p.getUuid());
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void removeMemberFromTenant(Person p, Tenant t) {
    final Handle handle = getDbHandle();
    try {
      final TenantBatch tb = handle.attach(TenantBatch.class);
      tb.updateMemberOfTenant(p.getUuid(), null);
      // Evict the person from the domain users cache
      personCache.evictFromCacheByPersonUuid(p.getUuid());
    } finally {
      closeDbHandle(handle);
    }
  }

  /**
   * TP-11: the consequences for the person's attachments when they join the destination tenant. An
   * attachment of another tenant that is used only by the person (as attachment or avatar) moves
   * along with them; when it is also used elsewhere, only the person's use of it is removed.
   */
  @Transactional
  public MembershipMovePreview getMembershipMovePreview(String personUuid,
      String destinationTenantUuid) {
    final Handle handle = getDbHandle();
    try {
      final List<AttachmentDetachment> transfers = new ArrayList<>();
      final List<AttachmentDetachment> detachments = new ArrayList<>();
      final String usedElsewhere = "(EXISTS (SELECT 1 FROM \"attachmentRelatedObjects\" o"
          + " WHERE o.\"attachmentUuid\" = a.uuid AND NOT (o.\"relatedObjectType\" = :type"
          + " AND o.\"relatedObjectUuid\" = :person))"
          + " OR EXISTS (SELECT 1 FROM \"entityAvatars\" o WHERE o.\"attachmentUuid\" = a.uuid"
          + " AND NOT (o.\"relatedObjectType\" = :type AND o.\"relatedObjectUuid\" = :person)))"
          + " AS elsewhere";
      for (final boolean avatar : List.of(false, true)) {
        handle
            .createQuery("/* membershipMove.attachments */ SELECT a.uuid AS attachmentuuid,"
                + " COALESCE(a.caption, a.\"fileName\") AS caption, " + usedElsewhere + " FROM \""
                + (avatar ? "entityAvatars" : "attachmentRelatedObjects") + "\" x"
                + " JOIN attachments a ON a.uuid = x.\"attachmentUuid\""
                + " WHERE x.\"relatedObjectType\" = :type AND x.\"relatedObjectUuid\" = :person"
                + " AND a.\"ownerTenantUuid\" IS DISTINCT FROM :dest")
            .bind("type", PersonDao.TABLE_NAME).bind("person", personUuid)
            .bind("dest", destinationTenantUuid).mapToMap().forEach(row -> {
              final AttachmentDetachment usage =
                  new AttachmentDetachment(String.valueOf(row.get("attachmentuuid")),
                      (String) row.get("caption"), PersonDao.TABLE_NAME, personUuid, avatar);
              (Boolean.TRUE.equals(row.get("elsewhere")) ? detachments : transfers).add(usage);
            });
      }
      return new MembershipMovePreview(transfers, detachments);
    } finally {
      closeDbHandle(handle);
    }
  }

  /**
   * TP-03: makes the person a member of the tenant (and so its owner, for a user), moving the
   * attachments only they use and removing their use of the others (TP-11). Everything is checked
   * again in the same transaction; when the consequences differ from those acknowledged, nothing
   * changes. The access request is removed.
   *
   * @return the consequences, as carried out
   */
  @Transactional
  public MembershipMovePreview moveMember(Person person, Tenant tenant, String acknowledgement) {
    return movePerson(person, tenant, acknowledgement, false);
  }

  /**
   * TP-50: a platform administrator moves a person to the tenant, without a request: an ANET user
   * becomes a member (and so their person record is owned by it), any other person's record only
   * changes owner. The attachments follow TP-11, as in {@link #moveMember}, and any open access
   * request of the person is cleared.
   *
   * @return the consequences, as carried out
   */
  @Transactional
  public MembershipMovePreview movePersonToTenant(Person person, Tenant tenant,
      String acknowledgement) {
    return movePerson(person, tenant, acknowledgement, true);
  }

  private MembershipMovePreview movePerson(Person person, Tenant tenant, String acknowledgement,
      boolean byPlatformAdministrator) {
    final Handle handle = getDbHandle();
    try {
      // Serialize concurrent changes to this person
      handle
          .createQuery("/* membershipMove.lock */ SELECT uuid FROM people"
              + " WHERE uuid = :person FOR UPDATE")
          .bind("person", person.getUuid()).mapTo(String.class).one();
      final MembershipMovePreview preview =
          getMembershipMovePreview(person.getUuid(), tenant.getUuid());
      if (!preview.getAcknowledgement().equals(acknowledgement)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT,
            "The consequences of joining this tenant have changed; please review them again");
      }
      for (final AttachmentDetachment transfer : preview.getTransfers()) {
        handle
            .createUpdate("/* membershipMove.transfer */ UPDATE attachments"
                + " SET \"ownerTenantUuid\" = :dest WHERE uuid = :attachmentUuid")
            .bind("dest", tenant.getUuid()).bind("attachmentUuid", transfer.getAttachmentUuid())
            .execute();
      }
      for (final AttachmentDetachment detachment : preview.getDetachments()) {
        handle
            .createUpdate("/* membershipMove.detach */ DELETE FROM \""
                + (detachment.isAvatar() ? "entityAvatars" : "attachmentRelatedObjects") + "\""
                + " WHERE \"attachmentUuid\" = :attachmentUuid"
                + " AND \"relatedObjectType\" = :type AND \"relatedObjectUuid\" = :person")
            .bind("attachmentUuid", detachment.getAttachmentUuid())
            .bind("type", PersonDao.TABLE_NAME).bind("person", person.getUuid()).execute();
      }
      final TenantBatch tb = handle.attach(TenantBatch.class);
      if (!byPlatformAdministrator) {
        tb.removeAccessRequestFromTenant(person.getUuid(), tenant.getUuid());
        tb.updateMemberOfTenant(person.getUuid(), tenant.getUuid());
      } else {
        tb.removeAccessRequests(person.getUuid());
        if (Boolean.TRUE.equals(person.getUser())) {
          tb.updateMemberOfTenant(person.getUuid(), tenant.getUuid());
        } else {
          tb.updateOwnerTenant(person.getUuid(), tenant.getUuid());
        }
      }
      personCache.evictFromCacheByPersonUuid(person.getUuid());
      return preview;
    } finally {
      closeDbHandle(handle);
    }
  }

  class TenantAdministrativePositionsBatcher extends ForeignKeyBatcher<Position> {
    private static final String SQL = "/* batch.getTenantAdministrativePositions */"
        + " SELECT people.\"ownerTenantUuid\" AS \"tenantUuid\"," + PositionDao.POSITION_FIELDS
        + " FROM positions"
        + " INNER JOIN \"peoplePositions\" ON \"peoplePositions\".\"positionUuid\" = positions.uuid"
        + " INNER JOIN people ON people.uuid = \"peoplePositions\".\"personUuid\""
        + " WHERE positions.type = :adminType"
        + " AND \"peoplePositions\".primary IS TRUE AND \"peoplePositions\".\"endedAt\" IS NULL"
        + " AND people.\"user\" IS TRUE AND people.\"ownerTenantUuid\" IN ( <foreignKeys> )"
        + " ORDER BY positions.name, positions.uuid";
    private static final Map<String, Object> additionalParams = new HashMap<>();

    static {
      additionalParams.put("adminType", DaoUtils.getEnumId(Position.PositionType.ADMINISTRATOR));
    }

    public TenantAdministrativePositionsBatcher() {
      super(TenantDao.this.databaseHandler, SQL, "foreignKeys", new PositionMapper(), "tenantUuid",
          additionalParams);
    }
  }

  public List<List<Position>> getAdministrativePositions(List<String> foreignKeys) {
    return new TenantAdministrativePositionsBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<Position>> getAdministrativePositionsForTenant(
      GraphQLContext context, String tenantUuid) {
    return new ForeignKeyFetcher<Position>().load(context,
        FkDataLoaderKey.TENANT_ADMINISTRATIVE_POSITIONS, tenantUuid);
  }

  @Transactional
  public List<Tenant> getTenantsAdministratedByPosition(String positionUuid) {
    final Handle handle = getDbHandle();
    try {
      final String sql = "/* getTenantsAdministratedByPosition */ SELECT positions.uuid, "
          + TENANT_FIELDS + " FROM " + TABLE_NAME
          + " INNER JOIN people ON people.\"ownerTenantUuid\" = tenants.uuid"
          + " AND people.\"user\" IS TRUE"
          + " INNER JOIN \"peoplePositions\" ON \"peoplePositions\".\"personUuid\" = people.uuid"
          + " INNER JOIN positions ON positions.uuid = \"peoplePositions\".\"positionUuid\""
          + " WHERE positions.uuid = :positionUuid AND positions.type = :adminType"
          + " AND \"peoplePositions\".primary IS TRUE AND \"peoplePositions\".\"endedAt\" IS NULL"
          + " ORDER BY tenants.name";
      return handle.createQuery(sql).bind("positionUuid", positionUuid)
          .bind("adminType", DaoUtils.getEnumId(Position.PositionType.ADMINISTRATOR))
          .map(new TenantMapper()).list();
    } finally {
      closeDbHandle(handle);
    }
  }
}
