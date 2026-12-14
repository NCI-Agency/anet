package mil.dds.anet.search;

import java.security.Principal;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Position.PositionType;
import mil.dds.anet.database.PersonTenantProfileDao;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.PersonalData;
import mil.dds.anet.utils.PersonalDataAccess;

/**
 * Keeps searches from disclosing data in tenant profiles that the user can't see (TP-52). This is
 * {@link PersonalDataAccess#canSee(Person, PersonalData)} expressed in SQL, for the table
 * <code>people</code>.
 */
public class PersonalDataSearch {

  private static final String NOT_PLATFORM_ADMINISTRATOR =
      "NOT EXISTS (SELECT 1 FROM positions WHERE positions.\"currentPersonUuid\" = people.uuid"
          + " AND positions.type = " + DaoUtils.getEnumId(PositionType.PLATFORM_ADMINISTRATOR)
          + ")";

  private final AbstractSearchQueryBuilder<?, ?> qb;
  private final boolean unlimited;
  private final PersonalDataAccess access;
  private final String mayEdit;

  public PersonalDataSearch(AbstractSearchQueryBuilder<?, ?> qb, Principal principal) {
    this.qb = qb;
    // Without a principal, or for the system user, it's a search by the server itself
    this.unlimited =
        principal == null || principal instanceof Person user && Person.isSystemUser(user);
    this.access = unlimited ? null : PersonalDataAccess.of(principal);
    this.mayEdit =
        !unlimited && principal instanceof Person user ? getMayEditClause(user) : "FALSE";
    if (!unlimited && access.actingTenantUuid() != null) {
      qb.addSqlArg("personalDataTenantUuid", access.actingTenantUuid());
    }
  }

  /**
   * @return the condition for a person in <code>people</code> of whom the user can see this data in
   *         the tenant profile
   */
  private String getCanSeeClause(PersonalData data) {
    if (unlimited) {
      return "TRUE";
    }
    return access.visibleInTenant().contains(data)
        ? String.format("(%1$s OR %2$s)", "people.\"ownerTenantUuid\" = :personalDataTenantUuid",
            mayEdit)
        : mayEdit;
  }

  /**
   * @return the condition for a person in <code>people</code> with a biography the user can see
   */
  public String getHasBiographyClause() {
    return String.format("(people.biography IS NOT NULL OR %1$s AND EXISTS (SELECT 1"
        + " FROM \"personTenantProfiles\" ptp WHERE ptp.\"personUuid\" = people.uuid"
        + " AND ptp.biography IS NOT NULL))", getCanSeeClause(PersonalData.BIOGRAPHY));
  }

  /**
   * @return the condition for a person in <code>people</code> with an email address on this network
   *         that the user can see
   */
  public String getHasEmailAddressClause(String emailNetwork) {
    qb.addSqlArg("personEmailNetwork", emailNetwork);
    return String.format(
        "EXISTS (SELECT 1 FROM (%1$s) ea WHERE ea.\"personUuid\" = people.uuid"
            + " AND ea.network = :personEmailNetwork AND (ea.\"isPublic\" OR %2$s))",
        PersonTenantProfileDao.ALL_EMAIL_ADDRESSES_SQL,
        getCanSeeClause(PersonalData.EMAIL_ADDRESSES));
  }

  // See PersonResource.hasPermission()
  private String getMayEditClause(Person user) {
    final String self = "people.uuid = :personalDataUserUuid";
    qb.addSqlArg("personalDataUserUuid", DaoUtils.getUuid(user));
    if (access.actingTenantUuid() == null || !AuthUtils.isSuperuser(user)) {
      return String.format("(%1$s)", self);
    }
    final String inTenant = "people.\"ownerTenantUuid\" = :personalDataTenantUuid";
    if (AuthUtils.isPlatformAdmin(user)) {
      return String.format("(%1$s OR people.\"ownerTenantUuid\" IS NULL OR %2$s)", self, inTenant);
    }
    if (AuthUtils.isAdmin(user)) {
      return String.format("(%1$s OR (people.\"ownerTenantUuid\" IS NULL OR %2$s) AND %3$s)", self,
          inTenant, NOT_PLATFORM_ADMINISTRATOR);
    }
    return String.format("(%1$s OR %2$s AND %3$s AND %4$s)", self, inTenant,
        NOT_PLATFORM_ADMINISTRATOR, getNotInOtherOrganizationClause(user));
  }

  // Superusers may edit people without a position, and those in the organizations they administer
  private String getNotInOtherOrganizationClause(Person user) {
    final String inAnyPosition =
        "SELECT 1 FROM positions WHERE positions.\"currentPersonUuid\" = people.uuid";
    final Position position = DaoUtils.getPosition(user);
    if (AuthUtils.isSuperUserThatCanEditAllOrganizationsOrTasks(user)) {
      return "TRUE";
    }
    final Set<String> orgUuids = AuthUtils.getAdministratedOrgUuids(position);
    if (orgUuids.isEmpty()) {
      return String.format("NOT EXISTS (%1$s)", inAnyPosition);
    }
    qb.addListArg("personalDataOrgUuids", orgUuids.stream().toList());
    return String.format(
        "NOT EXISTS (%1$s AND (positions.\"organizationUuid\" IS NULL"
            + " OR positions.\"organizationUuid\" NOT IN ( <personalDataOrgUuids> )))",
        inAnyPosition);
  }

  /**
   * The full-text index of people only has their public data; the tenant profiles have an index of
   * their own, with a column for each field. This finds the people that match with what the user
   * can see of these included.
   *
   * @return a query for the uuids of the people that match, or null when this adds nothing
   */
  public String getTenantProfileTextQuery(String tsQuery, String tsQueryAnyWord) {
    if (!unlimited && access.visibleInTenant().isEmpty() && "FALSE".equals(mayEdit)) {
      return null;
    }
    final String visibleText = Arrays.stream(PersonalData.values())
        .map(data -> String.format("CASE WHEN %1$s THEN ptp.\"%2$s\" ELSE ''::tsvector END",
            getCanSeeClause(data), data.getFieldName()))
        .collect(Collectors.joining(" || "));
    // Only worth looking at when at least one of the words is in the tenant profile: the index on
    // full_text finds those first, and only for them what the user can see is checked
    return String.format(
        "SELECT people.uuid FROM \"mv_fts_personTenantProfiles\" ptp"
            + " JOIN people ON people.uuid = ptp.\"personUuid\""
            + " JOIN mv_fts_people ON mv_fts_people.uuid = people.uuid"
            + " WHERE ptp.full_text @@ %2$s AND (%1$s) @@ %2$s"
            + " AND (mv_fts_people.full_text || %1$s) @@ %3$s",
        visibleText, tsQueryAnyWord, tsQuery);
  }
}
