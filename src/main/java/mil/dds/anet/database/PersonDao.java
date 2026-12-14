package mil.dds.anet.database;

import com.google.common.collect.ObjectArrays;
import graphql.GraphQLContext;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.beans.EmailAddress;
import mil.dds.anet.beans.EntityAvatar;
import mil.dds.anet.beans.MergedEntity;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.PersonPositionHistory;
import mil.dds.anet.beans.PersonPreference;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.PersonSearchQuery;
import mil.dds.anet.database.cache.PersonCache;
import mil.dds.anet.database.mappers.PersonMapper;
import mil.dds.anet.database.mappers.PersonPositionHistoryMapper;
import mil.dds.anet.database.mappers.PersonPreferenceMapper;
import mil.dds.anet.database.mappers.PositionMapper;
import mil.dds.anet.emails.AnetEmailAction;
import mil.dds.anet.search.pg.PostgresqlPersonSearcher;
import mil.dds.anet.threads.AnetEmailWorker;
import mil.dds.anet.utils.AnetAuditLogger;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.FkDataLoaderKey;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.ForeignKeyFetcher;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.statement.Query;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PersonDao extends AnetSubscribableObjectDao<Person, PersonSearchQuery> {

  // Must always retrieve these e.g. for ORDER BY
  public static final String[] minimalFields =
      {"uuid", "familyName", "givenName", "rank", "createdAt", "ownerTenantUuid"};
  public static final String[] additionalFields =
      {"status", "user", "phoneNumber", "biography", "obsoleteCountry", "countryUuid", "gender",
          "endOfTourDate", "pendingVerification", "code", "updatedAt", "customFields"};
  public static final String[] allFields =
      ObjectArrays.concat(minimalFields, additionalFields, String.class);
  public static final String TABLE_NAME = "people";
  public static final String PERSON_FIELDS =
      DaoUtils.buildFieldAliases(TABLE_NAME, allFields, true);

  private final PersonCache personCache;

  public PersonDao(DatabaseHandler databaseHandler, PersonCache personCache) {
    super(databaseHandler);
    this.personCache = personCache;
  }

  @Override
  public Person getByUuid(String uuid) {
    return getByIds(Arrays.asList(uuid)).get(0);
  }

  class SelfIdBatcher extends IdBatcher<Person> {
    private static final String SQL = "/* batch.getPeopleByUuids */ SELECT " + PERSON_FIELDS
        + " FROM people WHERE uuid IN ( <uuids> )";

    public SelfIdBatcher() {
      super(PersonDao.this.databaseHandler, SQL, "uuids", new PersonMapper());
    }
  }

  @Override
  public List<Person> getByIds(List<String> uuids) {
    return new SelfIdBatcher().getByIds(uuids);
  }

  class PersonPositionHistoryBatcher extends ForeignKeyBatcher<PersonPositionHistory> {
    private static final String SQL =
        "/* batch.getPersonPositionHistory */ SELECT * FROM \"peoplePositions\" "
            + "WHERE \"personUuid\" IN ( <foreignKeys> ) ORDER BY \"createdAt\" ASC";

    public PersonPositionHistoryBatcher() {
      super(PersonDao.this.databaseHandler, SQL, "foreignKeys", new PersonPositionHistoryMapper(),
          "personUuid");
    }
  }

  public List<List<PersonPositionHistory>> getPersonPositionHistory(List<String> foreignKeys) {
    return new PersonPositionHistoryBatcher().getByForeignKeys(foreignKeys);
  }

  class PersonPreferenceBatcher extends ForeignKeyBatcher<PersonPreference> {
    private static final String SQL =
        "/* batch.getPersonPreferences */ SELECT * FROM \"peoplePreferences\" "
            + "WHERE \"personUuid\" IN ( <foreignKeys> )";

    public PersonPreferenceBatcher() {
      super(PersonDao.this.databaseHandler, SQL, "foreignKeys", new PersonPreferenceMapper(),
          "personUuid");
    }
  }

  public List<List<PersonPreference>> getPersonPreferences(List<String> foreignKeys) {
    return new PersonPreferenceBatcher().getByForeignKeys(foreignKeys);
  }

  @Override
  public Person insertInternal(Person p) {
    final Handle handle = getDbHandle();
    try {
      final String sql = "/* personInsert */ INSERT INTO people "
          + "(uuid, \"ownerTenantUuid\", \"familyName\", \"givenName\", status, \"user\", \"phoneNumber\", rank, "
          + "\"pendingVerification\", gender, \"countryUuid\", code, \"endOfTourDate\", biography, "
          + "\"createdAt\", \"updatedAt\", \"customFields\") "
          + "VALUES (:uuid, :ownerTenantUuid, :familyName, :givenName, :status, :user, :phoneNumber, :rank, "
          + ":pendingVerification, :gender, :countryUuid, :code, :endOfTourDate, :biography, "
          + ":createdAt, :updatedAt, :customFields)";
      handle.createUpdate(sql).bindBean(p)
          .bind("phoneNumber", PersonMapper.getPhoneNumberJson(p.getPhoneNumber()))
          .bind("createdAt", DaoUtils.asLocalDateTime(p.getCreatedAt()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(p.getUpdatedAt()))
          .bind("endOfTourDate", DaoUtils.asLocalDateTime(p.getEndOfTourDate()))
          .bind("status", DaoUtils.getEnumId(p.getStatus())).execute();
      personCache.evictFromCache(p);
      return p;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int updateAuthenticationDetails(Person p) {
    final Handle handle = getDbHandle();
    try {
      DaoUtils.setUpdateFields(p);
      final String sql = "/* personUpdateAuthenticationDetails */ UPDATE people "
          + "SET status = :status, \"user\" = :user, \"pendingVerification\" = :pendingVerification, "
          + "\"endOfTourDate\" = :endOfTourDate, \"updatedAt\" = :updatedAt WHERE uuid = :uuid";
      final int nr = handle.createUpdate(sql).bindBean(p)
          .bind("updatedAt", DaoUtils.asLocalDateTime(p.getUpdatedAt()))
          .bind("endOfTourDate", DaoUtils.asLocalDateTime(p.getEndOfTourDate()))
          .bind("status", DaoUtils.getEnumId(p.getStatus())).execute();
      // Evict original person as well as current person
      personCache.evictFromCacheByPersonUuid(p.getUuid());
      personCache.evictFromCache(p);
      // No need to update subscriptions, this is an internal change
      return nr;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public int updateInternal(Person p) {
    final Handle handle = getDbHandle();
    try {
      final String sql = "/* personUpdate */ UPDATE people "
          + "SET \"familyName\" = :familyName, \"givenName\" = :givenName, status = :status, \"user\" = :user, "
          + "gender = :gender, \"obsoleteCountry\" = :obsoleteCountry, \"countryUuid\" = :countryUuid, "
          + "code = :code, \"phoneNumber\" = :phoneNumber, rank = :rank, biography = :biography, "
          + "\"pendingVerification\" = :pendingVerification, "
          + "\"updatedAt\" = :updatedAt, \"customFields\" = :customFields, \"endOfTourDate\" = :endOfTourDate "
          + "WHERE uuid = :uuid";

      final int nr = handle.createUpdate(sql).bindBean(p)
          .bind("phoneNumber", PersonMapper.getPhoneNumberJson(p.getPhoneNumber()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(p.getUpdatedAt()))
          .bind("endOfTourDate", DaoUtils.asLocalDateTime(p.getEndOfTourDate()))
          .bind("status", DaoUtils.getEnumId(p.getStatus())).execute();
      // Evict original person as well as current person
      personCache.evictFromCacheByPersonUuid(p.getUuid());
      personCache.evictFromCache(p);
      return nr;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public AnetBeanList<Person> search(PersonSearchQuery query) {
    return search(null, query);
  }

  public AnetBeanList<Person> search(Set<String> subFields, PersonSearchQuery query) {
    return new PostgresqlPersonSearcher(databaseHandler).runSearch(subFields, query);
  }

  @Transactional
  // Used by the MART IMPORT
  public List<Person> findByEmailAddress(String emailAddress) {
    final Handle handle = getDbHandle();
    try {
      if (Utils.isEmptyOrNull(emailAddress)) {
        return Collections.emptyList();
      }
      return handle
          .createQuery("/* findByEmailAddress */ SELECT " + PERSON_FIELDS + ","
              + PositionDao.POSITION_FIELDS + "FROM people "
              + "LEFT JOIN \"peoplePositions\" pp ON pp.\"personUuid\" = people.uuid "
              + "AND pp.\"endedAt\" IS NULL AND pp.primary IS TRUE "
              + "LEFT JOIN positions ON positions.uuid = pp.\"positionUuid\" "
              + "WHERE people.status = :status AND people.uuid IN (SELECT ea.\"personUuid\" FROM ("
              + PersonTenantProfileDao.ALL_EMAIL_ADDRESSES_SQL
              + ") ea WHERE ea.address = :emailAddress)")
          .bind("emailAddress", emailAddress)
          .bind("status", DaoUtils.getEnumId(WithStatus.Status.ACTIVE)).map(new PersonMapper())
          .list();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public List<Person> findByDomainUsername(String domainUsername, boolean activeUser) {
    final Handle handle = getDbHandle();
    try {
      if (Utils.isEmptyOrNull(domainUsername)) {
        return Collections.emptyList();
      }
      final Person person = personCache.getFromCache(domainUsername);
      if (person != null) {
        return Collections.singletonList(person);
      }
      final StringBuilder sql = new StringBuilder("/* findByDomainUsername */ SELECT "
          + PERSON_FIELDS + "," + PositionDao.POSITION_FIELDS + "," + UserDao.USER_FIELDS
          + "FROM people JOIN users ON people.uuid = users.\"personUuid\" "
          + "LEFT JOIN \"peoplePositions\" pp ON pp.\"personUuid\" = people.uuid "
          + "AND pp.\"endedAt\" IS NULL AND pp.primary IS TRUE "
          + "LEFT JOIN positions ON positions.uuid = pp.\"positionUuid\" "
          + "WHERE users.\"domainUsername\" = :domainUsername");
      if (activeUser) {
        sql.append(" AND people.user = :user AND people.status != :inactiveStatus");
      }
      final Query query = handle.createQuery(sql.toString()).bind("domainUsername", domainUsername);
      if (activeUser) {
        query.bind("user", true).bind("inactiveStatus",
            DaoUtils.getEnumId(WithStatus.Status.INACTIVE));
      }
      final List<Person> people = query.map(new PersonMapper()).list();
      // There should be at most one match since domainUsername must be unique
      people.forEach(personCache::putInCache);
      return people;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int approve(Person person) {
    final Handle handle = getDbHandle();
    try {
      DaoUtils.setUpdateFields(person);
      final int nr = handle
          .createUpdate("UPDATE people SET \"pendingVerification\" = :pendingVerification,"
              + " \"updatedAt\" = :updatedAt WHERE uuid = :uuid")
          .bindBean(person).bind("updatedAt", DaoUtils.asLocalDateTime(person.getUpdatedAt()))
          .bind("pendingVerification", false).execute();
      // Evict the person from the domain users cache
      personCache.evictFromCacheByPersonUuid(person.getUuid());
      return nr;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public int deleteInternal(String personUuid) {
    final Handle handle = getDbHandle();
    try {
      engine().getPersonTenantProfileDao().deleteForPerson(personUuid);
      // Just delete the person; if it fails, this means it still has relations
      final int nr = handle.createUpdate("DELETE FROM people WHERE uuid = :personUuid")
          .bind("personUuid", personUuid).execute();
      // Evict the person from the domain users cache
      personCache.evictFromCacheByPersonUuid(personUuid);
      return nr;
    } finally {
      closeDbHandle(handle);
    }
  }

  /** TP-40: what a merge redirects or removes, and whose owners it must not change. */
  private static final List<ForeignReference> MERGE_REFERENCES = List.of(
      ForeignReference.linked("reports", "reportPeople", "reportUuid", "personUuid", "reports"),
      ForeignReference.linked("reports", "reportActions", "reportUuid", "personUuid", "reports"),
      ForeignReference.linked("reports", "comments", "reportUuid", "authorUuid", "reports"),
      ForeignReference.REPORT_AUTHORIZED_MEMBERS,
      ForeignReference.owned("attachments", "attachments", "authorUuid"),
      ForeignReference.RELATED_ATTACHMENTS,
      ForeignReference.owned("assessments", "assessments", "authorUuid"),
      ForeignReference.RELATED_ASSESSMENTS, ForeignReference.owned("notes", "notes", "authorUuid"),
      ForeignReference.RELATED_NOTES, ForeignReference.RELATED_COMMUNITIES,
      ForeignReference.linked("events", "eventPeople", "eventUuid", "personUuid", "events"),
      ForeignReference.linkedPositions("position history", "peoplePositions", "positionUuid",
          "personUuid"),
      ForeignReference.owned("MART imports", "martImportedReports", "personUuid", "tenantUuid"));

  @Transactional
  public int mergePeople(Person winner, Person loser, boolean useWinnerPositionHistory) {
    assertNoForeignReferences(PersonDao.TABLE_NAME, loser.getUuid(),
        loser.getOwnerTenantUuid() == null ? winner.getUuid() : loser.getUuid(), MERGE_REFERENCES);
    if (!useWinnerPositionHistory) {
      // The survivor's own position history is replaced by the merged person's
      assertNoForeignReferences(PersonDao.TABLE_NAME, winner.getUuid(), List.of(ForeignReference
          .linkedPositions("position history", "peoplePositions", "positionUuid", "personUuid")));
    }
    final Handle handle = getDbHandle();
    try {
      final String winnerUuid = winner.getUuid();
      final String loserUuid = loser.getUuid();

      // Update the winner's fields
      update(winner);

      // Update user accounts
      updateForMerge("users", "personUuid", winnerUuid, loserUuid);

      // For reports where both winner and loser are in the reportPeople:
      // 1. set winner's isPrimary, isAttendee, isAuthor and isInterlocutor flags to the logical OR
      // of both
      final String sqlUpd = "WITH dups AS ( SELECT"
          + "  rpw.\"reportUuid\" AS wreportuuid, rpw.\"personUuid\" AS wpersonuuid,"
          + "  rpw.\"isPrimary\" AS wprimary, rpl.\"isPrimary\" AS lprimary,"
          + "  rpw.\"isAttendee\" AS wattendee, rpl.\"isAttendee\" AS lattendee,"
          + "  rpw.\"isAuthor\" AS wauthor, rpl.\"isAuthor\" AS lauthor,"
          + "  rpw.\"isInterlocutor\" AS winterlocutor, rpl.\"isInterlocutor\" AS linterlocutor,"
          + "  rpl.\"reportPositionUuid\" AS lreportpositionuuid FROM \"reportPeople\" rpw"
          + "  JOIN \"reportPeople\" rpl ON rpl.\"reportUuid\" = rpw.\"reportUuid\""
          + "  WHERE rpw.\"personUuid\" = :winnerUuid AND rpl.\"personUuid\" = :loserUuid )"
          + " UPDATE \"reportPeople\" SET \"isPrimary\" = (dups.wprimary OR dups.lprimary),"
          + " \"isAttendee\" = (dups.wattendee OR dups.lattendee),"
          + " \"isAuthor\" = (dups.wauthor OR dups.lauthor),"
          + " \"isInterlocutor\" = (dups.winterlocutor OR dups.linterlocutor)"
          + (useWinnerPositionHistory ? "" : ", \"reportPositionUuid\" = dups.lreportpositionuuid")
          + " FROM dups WHERE \"reportPeople\".\"reportUuid\" = dups.wreportuuid"
          + " AND \"reportPeople\".\"personUuid\" = dups.wpersonuuid";

      handle.createUpdate(sqlUpd).bind("winnerUuid", winnerUuid).bind("loserUuid", loserUuid)
          .execute();

      // 2. delete the loser so we don't have duplicates
      final String sqlDel = "WITH dups AS ( SELECT"
          + "  rpl.\"reportUuid\" AS lreportuuid, rpl.\"personUuid\" AS lpersonuuid"
          + "  FROM \"reportPeople\" rpw"
          + "  JOIN \"reportPeople\" rpl ON rpl.\"reportUuid\" = rpw.\"reportUuid\""
          + "  WHERE rpw.\"personUuid\" = :winnerUuid AND rpl.\"personUuid\" = :loserUuid )"
          + " DELETE FROM \"reportPeople\" USING dups"
          + " WHERE \"reportPeople\".\"reportUuid\" = dups.lreportuuid"
          + " AND \"reportPeople\".\"personUuid\" = dups.lpersonuuid";
      handle.createUpdate(sqlDel).bind("winnerUuid", winnerUuid).bind("loserUuid", loserUuid)
          .execute();

      // Update report people, should now be unique
      updateForMerge("reportPeople", "personUuid", winnerUuid, loserUuid);

      // Update approvals this person might have done
      updateForMerge("reportActions", "personUuid", winnerUuid, loserUuid);

      // Update comment authors
      updateForMerge("comments", "authorUuid", winnerUuid, loserUuid);

      // Update attachment authors
      updateForMerge("attachments", "authorUuid", winnerUuid, loserUuid);

      if (useWinnerPositionHistory) {
        // Clear out loser's positions and history
        updatePosition(null, loserUuid);
        deleteForMerge("peoplePositions", "personUuid", loserUuid);
      } else {
        // Clear out winner's positions and history
        updatePosition(null, winnerUuid);
        deleteForMerge("peoplePositions", "personUuid", winnerUuid);
        // Move loser's positions to the winner
        updatePosition(winnerUuid, loserUuid);
        // Move loser's position history to winner
        updateForMerge("peoplePositions", "personUuid", winnerUuid, loserUuid);
      }

      // Update assessment authors
      updateForMerge("assessments", "authorUuid", winnerUuid, loserUuid);

      // Update assessments
      updateM2mForMerge("assessmentRelatedObjects", "assessmentUuid", "relatedObjectUuid",
          winnerUuid, loserUuid);

      // Update note authors
      updateForMerge("notes", "authorUuid", winnerUuid, loserUuid);

      // Update notes
      updateM2mForMerge("noteRelatedObjects", "noteUuid", "relatedObjectUuid", winnerUuid,
          loserUuid);

      // Update authorizationGroupRelatedObjects
      updateM2mForMerge("authorizationGroupRelatedObjects", "authorizationGroupUuid",
          "relatedObjectUuid", winnerUuid, loserUuid);

      // Update event people
      updateM2mForMerge("eventPeople", "eventUuid", "personUuid", winnerUuid, loserUuid);

      // Update imported MART reports
      updateForMerge("martImportedReports", "personUuid", winnerUuid, loserUuid);

      // Update saved searches
      updateForMerge("savedSearches", "ownerUuid", winnerUuid, loserUuid);

      // Update people preferences
      updateM2mForMerge("peoplePreferences", "preferenceUuid", "personUuid", winnerUuid, loserUuid);

      // Update attachments
      updateM2mForMerge("attachmentRelatedObjects", "attachmentUuid", "relatedObjectUuid",
          winnerUuid, loserUuid);
      // And update the avatar
      final EntityAvatarDao entityAvatarDao = engine().getEntityAvatarDao();
      entityAvatarDao.delete(PersonDao.TABLE_NAME, winnerUuid);
      entityAvatarDao.delete(PersonDao.TABLE_NAME, loserUuid);
      final EntityAvatar winnerEntityAvatar = winner.getEntityAvatar();
      if (winnerEntityAvatar != null) {
        winnerEntityAvatar.setRelatedObjectType(PersonDao.TABLE_NAME);
        winnerEntityAvatar.setRelatedObjectUuid(winnerUuid);
        entityAvatarDao.upsert(winnerEntityAvatar);
      }

      // Update authorizationGroupRelatedObjects
      updateM2mForMerge("authorizationGroupRelatedObjects", "authorizationGroupUuid",
          "relatedObjectUuid", winnerUuid, loserUuid);

      // Update reportAuthorizedMembers
      updateM2mForMerge("reportAuthorizedMembers", "reportUuid", "relatedObjectUuid", winnerUuid,
          loserUuid);

      // Update sensitive information authorship (TP-33)
      updateM2mForMerge(ReportSensitiveInformationDao.AUTHORS_TABLE_NAME,
          "reportsSensitiveInformationUuid", "personUuid", winnerUuid, loserUuid);
      updateM2mForMerge(CustomSensitiveInformationDao.AUTHORS_TABLE_NAME,
          "customSensitiveInformationUuid", "personUuid", winnerUuid, loserUuid);

      // Update emailAddresses
      final EmailAddressDao emailAddressDao = engine().getEmailAddressDao();
      emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, loserUuid, null);
      emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, winnerUuid,
          winner.getEmailAddresses());

      // Update the tenant profile for winner, and delete that of loser
      final PersonTenantProfileDao personTenantProfileDao = engine().getPersonTenantProfileDao();
      personTenantProfileDao.save(winnerUuid, winner.getTenantProfile());
      personTenantProfileDao.deleteForPerson(loserUuid);

      // Update customSensitiveInformation for winner
      DaoUtils.saveCustomSensitiveInformation(Person.SYSTEM_USER, PersonDao.TABLE_NAME, winnerUuid,
          winner.customSensitiveInformationKey(), winner.getCustomSensitiveInformation());
      // Delete customSensitiveInformation for loser
      deleteForMerge("customSensitiveInformation", "relatedObjectUuid", loserUuid);

      // Update subscriptions
      updateM2mForMerge("subscriptions", "subscriberUuid", "subscribedObjectUuid", winnerUuid,
          loserUuid);
      // Update subscriptionUpdates
      updateForMerge("subscriptionUpdates", "updatedObjectUuid", winnerUuid, loserUuid);

      // Finally, delete loser
      final int nrDeleted = deleteForMerge(PersonDao.TABLE_NAME, "uuid", loserUuid);
      if (nrDeleted > 0) {
        engine().getAdminDao()
            .insertMergedEntity(new MergedEntity(loserUuid, winnerUuid, Instant.now()));
      }

      // E.g. positions may have been updated, so evict from the cache
      personCache.evictFromCacheByPersonUuid(winner.getUuid());
      personCache.evictFromCacheByPersonUuid(loser.getUuid());
      return nrDeleted;
    } finally {
      closeDbHandle(handle);
    }
  }

  private void updatePosition(String newPersonUuidForPosition, String oldPersonUuidForPosition) {
    final Handle handle = getDbHandle();
    try {
      handle
          .createUpdate("/* personMergePositionAddPerson.update */ UPDATE positions "
              + "SET \"currentPersonUuid\" = :newPersonUuid, \"updatedAt\" = :updatedAt "
              + "WHERE \"currentPersonUuid\" = :oldPersonUuid")
          .bind("newPersonUuid", newPersonUuidForPosition)
          .bind("oldPersonUuid", oldPersonUuidForPosition)
          .bind("updatedAt", DaoUtils.asLocalDateTime(DaoUtils.truncateForUpdatedAt(Instant.now())))
          .execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<Position>> getAdditionalPositionsForPerson(GraphQLContext context,
      String personUuid) {
    return new ForeignKeyFetcher<Position>().load(context,
        FkDataLoaderKey.PERSON_PERSON_ADDITIONAL_POSITIONS, personUuid);
  }

  class PersonAdditionalPositionsBatcher extends ForeignKeyBatcher<Position> {
    private static final String SQL = "/* batch.getAdditionalPositionsForPerson */ SELECT "
        + PositionDao.POSITION_FIELDS
        + ", \"peoplePositions\".\"personUuid\" FROM \"peoplePositions\" "
        + "LEFT JOIN positions ON \"peoplePositions\".\"positionUuid\" = positions.uuid "
        + "WHERE \"peoplePositions\".\"personUuid\" IN ( <foreignKeys> ) "
        + "AND \"peoplePositions\".primary IS NOT TRUE AND \"peoplePositions\".\"endedAt\" IS NULL "
        + "ORDER BY positions.name, positions.uuid";

    public PersonAdditionalPositionsBatcher() {
      super(PersonDao.this.databaseHandler, SQL, "foreignKeys", new PositionMapper(), "personUuid");
    }
  }

  public List<List<Position>> getPersonAdditionalPositions(List<String> foreignKeys) {
    return new PersonDao.PersonAdditionalPositionsBatcher().getByForeignKeys(foreignKeys);
  }


  public CompletableFuture<List<PersonPositionHistory>> getPositionHistory(GraphQLContext context,
      String personUuid) {
    return new ForeignKeyFetcher<PersonPositionHistory>().load(context,
        FkDataLoaderKey.PERSON_PERSON_POSITION_HISTORY, personUuid);
  }

  @Transactional
  public void clearEmptyBiographies() {
    final Handle handle = getDbHandle();
    try {
      // Search all people with a not null biography field
      final PersonSearchQuery query = new PersonSearchQuery();
      query.setPageSize(0);
      query.setHasBiography(true);
      final List<Person> persons = search(query).getList();

      final PersonTenantProfileDao personTenantProfileDao = engine().getPersonTenantProfileDao();
      // For each person with an empty html biography, set this one to null
      for (final Person p : persons) {
        // Either of the two may be missing
        final boolean clearPublic = p.getBiography() != null && Utils.isEmptyHtml(p.getBiography());
        final boolean clearInTenant =
            personTenantProfileDao.getTenantProfilesForPeople(List.of(p.getUuid())).getFirst()
                .stream().anyMatch(profile -> profile.getBiography() != null
                    && Utils.isEmptyHtml(profile.getBiography()));
        if (clearPublic) {
          handle.createUpdate(
              "/* updatePersonBiography */ UPDATE people SET biography = NULL WHERE uuid = :uuid")
              .bind("uuid", p.getUuid()).execute();
        }
        if (clearInTenant) {
          personTenantProfileDao.clearBiography(p.getUuid());
        }
        if (clearPublic || clearInTenant) {
          AnetAuditLogger.log(AuditTrail.getUpdateInstance(null, TABLE_NAME, p,
              "has an empty html biography, set to null by the system"));
          personCache.evictFromCacheByPersonUuid(p.getUuid());
        }
      }
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public SubscriptionUpdateGroup getSubscriptionUpdate(Person obj, String auditTrailUuid,
      boolean isDelete) {
    return getCommonSubscriptionUpdate(obj, TABLE_NAME, auditTrailUuid, "people.uuid", isDelete);
  }

  @Transactional
  public int updatePersonHistory(Person p) {
    final Handle handle = getDbHandle();
    try {
      final String personUuid = p.getUuid();
      // Delete old history
      final int numRows =
          handle.execute("DELETE FROM \"peoplePositions\"  WHERE \"personUuid\" = ?", personUuid);
      if (Utils.isEmptyOrNull(p.getPreviousPositions())) {
        updatePeoplePositions(DaoUtils.getUuid(p.getPosition()), personUuid, Instant.now(), null,
            true);
      } else {
        // Store the history as given
        for (final PersonPositionHistory history : p.getPreviousPositions()) {
          updatePeoplePositions(history.getPositionUuid(), personUuid, history.getStartTime(),
              history.getEndTime(), Boolean.TRUE.equals(history.getPrimary()));
        }
      }
      return numRows;
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  protected void updatePeoplePositions(final String positionUuid, final String personUuid,
      final Instant startTime, final Instant endTime, boolean primary) {
    final Handle handle = getDbHandle();
    try {
      if (positionUuid != null && personUuid != null) {
        handle
            .createUpdate("INSERT INTO \"peoplePositions\" "
                + "(\"positionUuid\", \"personUuid\", \"createdAt\", \"endedAt\", \"primary\") "
                + "VALUES (:positionUuid, :personUuid, :createdAt, :endedAt, :primary)")
            .bind("positionUuid", positionUuid).bind("personUuid", personUuid)
            .bind("createdAt", DaoUtils.asLocalDateTime(startTime))
            .bind("endedAt", DaoUtils.asLocalDateTime(endTime)).bind("primary", primary).execute();
      }
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<PersonPreference>> getPreferences(GraphQLContext context,
      String personUuid) {
    return new ForeignKeyFetcher<PersonPreference>().load(context,
        FkDataLoaderKey.PERSON_PERSON_PREFERENCES, personUuid);
  }

  public void sendEmailToPlatformAdmins(AnetEmailAction action, String tenantUuid) {
    final String emailNetworkForNotifications = Utils.getEmailNetworkForNotifications();
    final PersonSearchQuery adminQuery = new PersonSearchQuery();
    adminQuery.setPageSize(0);
    adminQuery.setStatus(WithStatus.Status.ACTIVE);
    adminQuery.setIsUser(true);
    adminQuery.setPositionType(List.of(Position.PositionType.PLATFORM_ADMINISTRATOR));
    adminQuery.setEmailNetwork(emailNetworkForNotifications);
    final AnetBeanList<Person> adminList = search(adminQuery);
    adminList.getList().forEach(admin -> {
      final List<String> emailAddresses =
          admin.loadNotificationEmailAddresses(engine().getContext(), emailNetworkForNotifications)
              .join().stream().map(EmailAddress::getAddress).toList();
      AnetEmailWorker.sendEmailAsync(action, emailAddresses, tenantUuid);
    });
  }

  public void sendEmailToAdministrators(Tenant tenant, AnetEmailAction action) {
    final String emailNetworkForNotifications = Utils.getEmailNetworkForNotifications();
    final Tenant existingTenant = engine().getTenantDao().getByUuid(tenant.getUuid());
    final List<Position> tenantAdministrativePositions =
        existingTenant.loadAdministrativePositions(engine().getContext()).join();
    final List<Person> administrators = tenantAdministrativePositions.stream()
        .map(tap -> tap.loadPerson(engine().getContext()).join()).filter(Objects::nonNull).toList();
    final AtomicBoolean emailSent = new AtomicBoolean(false);
    administrators.forEach(admin -> {
      final List<String> emailAddresses =
          admin.loadNotificationEmailAddresses(engine().getContext(), emailNetworkForNotifications)
              .join().stream().map(EmailAddress::getAddress).toList();
      if (AnetEmailWorker.sendEmailAsync(action, emailAddresses, tenant.getUuid())) {
        emailSent.set(true);
      }
    });
    if (!emailSent.get()) {
      // No ANET administrators to send mail to, fall back to the platform administrators
      sendEmailToPlatformAdmins(action, tenant.getUuid());
    }
  }

  public interface PersonBatch {
    // A user's person record is owned by their membership tenant; it keeps its last owner
    // when the membership is removed
    // A user's membership tenant is their owner; other people keep theirs
    @SqlUpdate("/* updateTenantForPerson */ UPDATE people SET \"ownerTenantUuid\" = :tenantUuid"
        + " WHERE uuid = :personUuid AND \"user\" IS TRUE")
    void updateTenantForPerson(@Bind("personUuid") String personUuid,
        @Bind("tenantUuid") String tenantUuid);

    @SqlUpdate("INSERT INTO \"tenantAccessRequests\" (\"personUuid\", \"tenantUuid\", \"createdAt\") "
        + "VALUES (:personUuid, :tenantUuid, :createdAt) ON CONFLICT (\"personUuid\") DO "
        + "UPDATE SET \"tenantUuid\" = :tenantUuid, \"createdAt\" = :createdAt")
    void upsertPersonTenantAccessRequest(@Bind("personUuid") String personUuid,
        @Bind("tenantUuid") String tenantUuid, @Bind("createdAt") LocalDateTime createdAt);

    @SqlUpdate("DELETE FROM \"tenantAccessRequests\" WHERE \"personUuid\" = :personUuid")
    void deletePersonTenantAccessRequest(@Bind("personUuid") String personUuid);
  }

  @Transactional
  public void upsertPersonTenantAccessRequest(Tenant t, Person p, Instant timestamp) {
    final Handle handle = getDbHandle();
    try {
      final PersonBatch pb = handle.attach(PersonBatch.class);
      pb.upsertPersonTenantAccessRequest(p.getUuid(), t.getUuid(),
          DaoUtils.asLocalDateTime(timestamp));
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void deletePersonTenantAccessRequest(String personUuid) {
    final Handle handle = getDbHandle();
    try {
      final PersonBatch pb = handle.attach(PersonBatch.class);
      pb.deletePersonTenantAccessRequest(personUuid);
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void updateTenantForPerson(String tenantUuid, String personUuid, boolean setTenant) {
    final Handle handle = getDbHandle();
    try {
      final PersonBatch pb = handle.attach(PersonBatch.class);
      pb.updateTenantForPerson(personUuid, setTenant ? tenantUuid : null);
    } finally {
      closeDbHandle(handle);
    }
  }
}
