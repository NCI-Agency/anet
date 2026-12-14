package mil.dds.anet.database;

import graphql.GraphQLContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.beans.PersonTenantProfile;
import mil.dds.anet.database.mappers.PersonMapper;
import mil.dds.anet.database.mappers.PersonTenantProfileMapper;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.FkDataLoaderKey;
import mil.dds.anet.views.ForeignKeyFetcher;
import org.jdbi.v3.core.Handle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the owning tenants of people record for themselves only (TP-52), including the email
 * addresses that have this as their related object.
 */
@Component
public class PersonTenantProfileDao extends AbstractDao {

  public static final String TABLE_NAME = "personTenantProfiles";

  /**
   * The email addresses of people by their <code>personUuid</code>, from both their public and
   * their tenant profiles. For use by ANET itself, as it has no access checks.
   */
  public static final String ALL_EMAIL_ADDRESSES_SQL =
      "SELECT ea.\"relatedObjectUuid\" AS \"personUuid\", ea.network, ea.address,"
          + " TRUE AS \"isPublic\" FROM \"emailAddresses\" ea"
          + " WHERE ea.\"relatedObjectType\" = 'people'"
          + " UNION ALL SELECT ptp.\"personUuid\", ea.network, ea.address, FALSE"
          + " FROM \"personTenantProfiles\" ptp JOIN \"emailAddresses\" ea"
          + " ON ea.\"relatedObjectType\" = 'personTenantProfiles'"
          + " AND ea.\"relatedObjectUuid\" = ptp.uuid";

  private final EmailAddressDao emailAddressDao;

  public PersonTenantProfileDao(DatabaseHandler databaseHandler, EmailAddressDao emailAddressDao) {
    super(databaseHandler);
    this.emailAddressDao = emailAddressDao;
  }

  class TenantProfilesBatcher extends ForeignKeyBatcher<PersonTenantProfile> {
    private static final String SQL = "/* batch.getTenantProfilesForPerson */ SELECT *"
        + " FROM \"personTenantProfiles\" WHERE \"personUuid\" IN ( <foreignKeys> )";

    public TenantProfilesBatcher() {
      super(PersonTenantProfileDao.this.databaseHandler, SQL, "foreignKeys",
          new PersonTenantProfileMapper(), "personUuid");
    }
  }

  public List<List<PersonTenantProfile>> getTenantProfilesForPeople(List<String> foreignKeys) {
    return new TenantProfilesBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<PersonTenantProfile>> getTenantProfiles(GraphQLContext context,
      String personUuid) {
    return new ForeignKeyFetcher<PersonTenantProfile>().load(context,
        FkDataLoaderKey.PERSON_TENANT_PROFILES, personUuid);
  }

  /**
   * Replaces the tenant profile of the person.
   *
   * @param profile the new profile, or null to leave the existing one as it is
   */
  @Transactional
  public void save(String personUuid, PersonTenantProfile profile) {
    if (profile == null) {
      return;
    }
    final Handle handle = getDbHandle();
    try {
      final String uuid = handle
          .createQuery("/* upsertPersonTenantProfile */ INSERT INTO \"personTenantProfiles\""
              + " (uuid, \"personUuid\", biography, \"phoneNumber\")"
              + " VALUES (:uuid, :personUuid, :biography, :phoneNumber)"
              + " ON CONFLICT (\"personUuid\") DO UPDATE"
              + " SET biography = EXCLUDED.biography, \"phoneNumber\" = EXCLUDED.\"phoneNumber\""
              + " RETURNING uuid")
          .bind("uuid", DaoUtils.getNewUuid()).bind("personUuid", personUuid)
          .bind("biography", profile.getBiography())
          .bind("phoneNumber", PersonMapper.getPhoneNumberJson(profile.getPhoneNumber()))
          .mapTo(String.class).one();
      emailAddressDao.updateEmailAddresses(TABLE_NAME, uuid, profile.getEmailAddresses());
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void deleteForPerson(String personUuid) {
    final Handle handle = getDbHandle();
    try {
      handle.createUpdate("/* deletePersonTenantProfileEmailAddresses */ DELETE"
          + " FROM \"emailAddresses\" WHERE \"relatedObjectType\" = '" + TABLE_NAME + "'"
          + " AND \"relatedObjectUuid\" IN (SELECT uuid FROM \"personTenantProfiles\""
          + " WHERE \"personUuid\" = :personUuid)").bind("personUuid", personUuid).execute();
      handle.createUpdate("/* deletePersonTenantProfile */ DELETE FROM \"personTenantProfiles\""
          + " WHERE \"personUuid\" = :personUuid").bind("personUuid", personUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public void clearBiography(String personUuid) {
    final Handle handle = getDbHandle();
    try {
      handle
          .createUpdate("/* clearPersonTenantProfileBiography */ UPDATE \"personTenantProfiles\""
              + " SET biography = NULL WHERE \"personUuid\" = :personUuid")
          .bind("personUuid", personUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }
}
