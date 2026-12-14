package mil.dds.anet.beans;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.google.common.base.Joiner;
import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLInputField;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.security.Principal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.recentActivity.Activity;
import mil.dds.anet.beans.search.ReportSearchQuery;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.graphql.AllowUnverifiedUsers;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.IdDataLoaderKey;
import mil.dds.anet.utils.InsertionOrderLinkedList;
import mil.dds.anet.utils.PersonalData;
import mil.dds.anet.utils.PersonalDataAccess;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.AbstractEmailableAnetBean;
import mil.dds.anet.views.UuidFetcher;

public class Person extends AbstractEmailableAnetBean implements WithOwnerTenant, Principal,
    RelatableObject, SubscribableObject, WithStatus, Comparable<Person> {

  public static final Person SYSTEM_USER;
  static {
    SYSTEM_USER = new Person();
    SYSTEM_USER.setUuid("-2");
  }

  public static boolean isSystemUser(Person user) {
    return SYSTEM_USER.equals(user);
  }

  public static final Comparator<Person> COMPARATOR = Comparator.comparing(Person::getFamilyName)
      .thenComparing(Person::getGivenName).thenComparing(Person::getUuid);

  @GraphQLQuery
  @GraphQLInputField
  private String familyName;
  @GraphQLQuery
  @GraphQLInputField
  private String givenName;
  @GraphQLQuery
  @GraphQLInputField
  private Status status = Status.ACTIVE;
  @GraphQLQuery
  @GraphQLInputField
  private Boolean user = false;
  @GraphQLQuery
  @GraphQLInputField
  private Boolean pendingVerification = false;
  @GraphQLQuery
  @GraphQLInputField
  private List<PhoneNumber> phoneNumber;
  @GraphQLQuery
  @GraphQLInputField
  private String gender;
  @GraphQLQuery
  @GraphQLInputField
  private String obsoleteCountry;
  // annotated below
  private ForeignObjectHolder<Location> country = new ForeignObjectHolder<>();
  @GraphQLQuery
  @GraphQLInputField
  private Instant endOfTourDate;
  @GraphQLQuery
  @GraphQLInputField
  private String rank;
  @GraphQLQuery
  @GraphQLInputField
  private String biography;
  // annotated below
  private List<User> users;
  // annotated below
  private Position position;
  // annotated below
  private List<Position> additionalPositions;
  // annotated below
  private List<PersonPositionHistory> previousPositions;
  // annotated below
  private List<AuthorizationGroup> authorizationGroups;
  // annotated below
  private List<PersonPreference> preferences;
  @GraphQLQuery
  @GraphQLInputField
  private String code;
  // annotated below
  private EntityAvatar entityAvatar;
  // annotated below
  private Tenant tenantAccessRequest;
  // annotated below
  private ForeignObjectHolder<Tenant> tenant = new ForeignObjectHolder<>();
  // annotated below
  private ForeignObjectHolder<Tenant> currentTenant = new ForeignObjectHolder<>();
  // The tenant this instance was last found to act for while it was active; not persisted, and
  // not copied into or out of the person cache
  private volatile String verifiedActiveTenantUuid;

  // non-GraphQL
  private Deque<Activity> recentActivities;
  private Set<String> authorizationGroupUuids;
  // annotated below; non-GraphQL input, assigned by the server
  private ForeignObjectHolder<Tenant> ownerTenant = new ForeignObjectHolder<>();
  // annotated below
  private PersonTenantProfile tenantProfile;

  @Override
  @AllowUnverifiedUsers
  public String getUuid() {
    return super.getUuid();
  }

  @Override
  @AllowUnverifiedUsers
  public Instant getUpdatedAt() {
    return super.getUpdatedAt();
  }

  @Override
  @AllowUnverifiedUsers
  public String getName() {
    // Principal name, combine givenName and familyName (optionally in all caps)
    final boolean allCaps = (boolean) ApplicationContextProvider.getDictionary()
        .getDictionaryEntry("fields.person.familyName.allCaps");
    return Joiner.on(" ").skipNulls().join(givenName,
        (familyName != null && allCaps) ? familyName.toUpperCase() : familyName);
  }

  @AllowUnverifiedUsers
  public String getFamilyName() {
    return familyName;
  }

  public void setFamilyName(String familyName) {
    this.familyName = Utils.trimStringReturnNull(familyName);
  }

  @AllowUnverifiedUsers
  public String getGivenName() {
    return givenName;
  }

  public void setGivenName(String givenName) {
    this.givenName = Utils.trimStringReturnNull(givenName);
  }

  @Override
  @AllowUnverifiedUsers
  public Status getStatus() {
    return status;
  }

  @Override
  public void setStatus(Status status) {
    this.status = status;
  }

  @AllowUnverifiedUsers
  public Boolean getUser() {
    return user;
  }

  public void setUser(Boolean user) {
    this.user = user;
  }

  @AllowUnverifiedUsers
  public Boolean getPendingVerification() {
    return pendingVerification;
  }

  public void setPendingVerification(Boolean pendingVerification) {
    this.pendingVerification = pendingVerification;
  }

  @AllowUnverifiedUsers
  public List<PhoneNumber> getPhoneNumber() {
    return phoneNumber;
  }

  public void setPhoneNumber(List<PhoneNumber> phoneNumber) {
    this.phoneNumber = withoutEmptyPhoneNumbers(phoneNumber);
  }

  static List<PhoneNumber> withoutEmptyPhoneNumbers(List<PhoneNumber> phoneNumber) {
    if (Utils.isEmptyOrNull(phoneNumber)) {
      return null;
    }
    final List<PhoneNumber> cleaned =
        phoneNumber.stream().filter(Person::nonEmptyPhoneNumber).toList();
    return cleaned.isEmpty() ? null : cleaned;
  }

  @AllowUnverifiedUsers
  public String getGender() {
    return gender;
  }

  public void setGender(String gender) {
    this.gender = Utils.trimStringReturnNull(gender);
  }

  @AllowUnverifiedUsers
  public String getObsoleteCountry() {
    return obsoleteCountry;
  }

  public void setObsoleteCountry(String obsoleteCountry) {
    this.obsoleteCountry = obsoleteCountry;
  }

  @GraphQLQuery(name = "country")
  @AllowUnverifiedUsers
  public CompletableFuture<Location> loadCountry(@GraphQLRootContext GraphQLContext context) {
    if (country.hasForeignObject()) {
      return CompletableFuture.completedFuture(country.getForeignObject());
    }
    return new UuidFetcher<Location>()
        .load(context, IdDataLoaderKey.LOCATIONS, country.getForeignUuid()).thenApply(o -> {
          country.setForeignObject(o);
          return o;
        });
  }

  @JsonIgnore
  public void setCountryUuid(String countryUuid) {
    this.country = new ForeignObjectHolder<>(countryUuid);
  }

  @JsonIgnore
  public String getCountryUuid() {
    return country.getForeignUuid();
  }

  @GraphQLInputField(name = "country")
  public void setCountry(Location country) {
    this.country = new ForeignObjectHolder<>(country);
  }

  public Location getCountry() {
    return country.getForeignObject();
  }

  @AllowUnverifiedUsers
  public Instant getEndOfTourDate() {
    return endOfTourDate;
  }

  public void setEndOfTourDate(Instant endOfTourDate) {
    this.endOfTourDate = endOfTourDate;
  }

  @AllowUnverifiedUsers
  public String getRank() {
    return rank;
  }

  public void setRank(String rank) {
    this.rank = Utils.trimStringReturnNull(rank);
  }

  @AllowUnverifiedUsers
  public String getBiography() {
    return biography;
  }

  public void setBiography(String biography) {
    this.biography = Utils.trimStringReturnNull(biography);
  }

  @GraphQLQuery(name = "users")
  @AllowUnverifiedUsers
  public CompletableFuture<List<User>> loadUsers(@GraphQLRootContext GraphQLContext context) {
    if (users != null) {
      return CompletableFuture.completedFuture(users);
    } else {
      return engine().getUserDao().getUsersForPerson(context, uuid).thenApply(o -> {
        users = o;
        return o;
      });
    }
  }

  public List<User> getUsers() {
    return users;
  }

  @GraphQLInputField(name = "users")
  public void setUsers(List<User> users) {
    this.users = users;
  }

  @GraphQLQuery(name = "position")
  public CompletableFuture<Position> loadPosition(@GraphQLRootContext GraphQLContext context) {
    return loadPositionByDate(context, null);
  }

  public CompletableFuture<Position> loadPositionByDate(GraphQLContext context, Instant when) {
    if (position != null) {
      return CompletableFuture.completedFuture(position);
    }
    return engine().getPositionDao().getPrimaryPositionForPerson(context, uuid, when)
        .thenApply(o -> {
          position = o;
          return o;
        });
  }

  @GraphQLInputField(name = "position")
  public void setPosition(Position position) {
    this.position = position;
  }

  public Position getPosition() {
    return position;
  }

  @GraphQLQuery(name = "additionalPositions")
  public CompletableFuture<List<Position>> loadAdditionalPositions(
      @GraphQLRootContext GraphQLContext context) {
    if (additionalPositions != null) {
      return CompletableFuture.completedFuture(additionalPositions);
    }
    return engine().getPersonDao().getAdditionalPositionsForPerson(context, uuid).thenApply(o -> {
      additionalPositions = o;
      return o;
    });
  }

  public List<Position> getAdditionalPositions() {
    return additionalPositions;
  }

  @GraphQLInputField(name = "additionalPositions")
  public void setAdditionalPositions(List<Position> additionalPositions) {
    this.additionalPositions = additionalPositions;
  }


  @GraphQLQuery(name = "previousPositions")
  public CompletableFuture<List<PersonPositionHistory>> loadPreviousPositions(
      @GraphQLRootContext GraphQLContext context) {
    if (previousPositions != null) {
      return CompletableFuture.completedFuture(previousPositions);
    }
    return engine().getPersonDao().getPositionHistory(context, uuid).thenApply(o -> {
      previousPositions = o;
      return o;
    });
  }

  public List<PersonPositionHistory> getPreviousPositions() {
    return previousPositions;
  }

  @GraphQLInputField(name = "previousPositions")
  public void setPreviousPositions(List<PersonPositionHistory> previousPositions) {
    this.previousPositions = previousPositions;
  }

  // TODO: batch load? (used in admin/MergePeople.js)
  @GraphQLQuery(name = "authoredReports")
  public CompletableFuture<AnetBeanList<Report>> loadAuthoredReports(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "query") ReportSearchQuery query) {
    if (query == null) {
      query = new ReportSearchQuery();
    }
    query.setAuthorUuid(uuid);
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    return engine().getReportDao().search(context, query);
  }

  // TODO: batch load? (used in admin/MergePeople.js)
  @GraphQLQuery(name = "attendedReports")
  public CompletableFuture<AnetBeanList<Report>> loadAttendedReports(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "query") ReportSearchQuery query) {
    if (query == null) {
      query = new ReportSearchQuery();
    }
    query.setAttendeeUuid(uuid);
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    return engine().getReportDao().search(context, query);
  }

  @JsonIgnore
  public Set<String> getAuthorizationGroupUuids() {
    if (isSystemUser(this)) {
      // The worker principal is not a persisted person; its sentinel is not a database UUID.
      return Set.of();
    }
    if (authorizationGroupUuids == null) {
      authorizationGroupUuids = engine().getAuthorizationGroupDao()
          .getAuthorizationGroupUuidsForRelatedObject(PersonDao.TABLE_NAME, uuid);
    }
    return authorizationGroupUuids;
  }

  @GraphQLQuery(name = "authorizationGroups")
  public List<AuthorizationGroup> loadAuthorizationGroups() {
    if (isSystemUser(this)) {
      return List.of();
    }
    if (authorizationGroups == null) {
      final Set<String> agUuids = getAuthorizationGroupUuids();
      if (agUuids != null) {
        authorizationGroups =
            engine().getAuthorizationGroupDao().getByIds(agUuids.stream().toList());
      }
    }
    return authorizationGroups;
  }

  @GraphQLQuery(name = "entityAvatar")
  public CompletableFuture<EntityAvatar> loadEntityAvatar(
      @GraphQLRootContext GraphQLContext context) {
    if (entityAvatar != null) {
      return CompletableFuture.completedFuture(entityAvatar);
    }
    return new UuidFetcher<EntityAvatar>().load(context, IdDataLoaderKey.ENTITY_AVATARS, uuid)
        .thenApply(o -> {
          entityAvatar = o;
          return o;
        });
  }

  @GraphQLInputField(name = "entityAvatar")
  public void setEntityAvatar(EntityAvatar entityAvatar) {
    this.entityAvatar = entityAvatar;
  }

  public EntityAvatar getEntityAvatar() {
    return this.entityAvatar;
  }

  @AllowUnverifiedUsers
  public String getCode() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  @JsonIgnore
  public Deque<Activity> getRecentActivities() {
    if (recentActivities == null) {
      return new InsertionOrderLinkedList<>();
    }
    return new InsertionOrderLinkedList<>(recentActivities);
  }

  @JsonIgnore
  public void setRecentActivities(Deque<Activity> recentActivities) {
    this.recentActivities = recentActivities;
  }

  @Override
  @GraphQLQuery(name = "emailAddresses")
  @AllowUnverifiedUsers
  public CompletableFuture<List<EmailAddress>> loadEmailAddresses(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "network") String network) {
    return super.loadEmailAddresses(context, network);
  }

  @GraphQLQuery(name = "preferences")
  public CompletableFuture<List<PersonPreference>> loadPreferences(
      @GraphQLRootContext GraphQLContext context) {
    if (preferences != null) {
      return CompletableFuture.completedFuture(preferences);
    }
    return engine().getPersonDao().getPreferences(context, uuid).thenApply(o -> {
      preferences = o;
      return o;
    });
  }

  public List<PersonPreference> getPreferences() {
    return preferences;
  }

  @GraphQLInputField(name = "preferences")
  public void setPreferences(List<PersonPreference> preferences) {
    this.preferences = preferences;
  }

  @GraphQLQuery(name = "tenantAccessRequest")
  @AllowUnverifiedUsers
  public CompletableFuture<Tenant> loadTenantAccessRequest(
      @GraphQLRootContext GraphQLContext context) {
    if (tenantAccessRequest != null) {
      return CompletableFuture.completedFuture(tenantAccessRequest);
    }
    return engine().getTenantDao().getTenantAccessRequestsForPerson(context, uuid).thenApply(o -> {
      tenantAccessRequest = Utils.isEmptyOrNull(o) ? null : o.getFirst();
      return tenantAccessRequest;
    });
  }

  public Tenant getTenantAccessRequest() {
    return tenantAccessRequest;
  }

  @GraphQLInputField(name = "tenantAccessRequest")
  public void setTenantAccessRequests(Tenant tenantAccessRequest) {
    this.tenantAccessRequest = tenantAccessRequest;
  }

  @GraphQLQuery(name = "tenant")
  @AllowUnverifiedUsers
  public CompletableFuture<Tenant> loadTenant(@GraphQLRootContext GraphQLContext context) {
    if (tenant.hasForeignObject()) {
      return CompletableFuture.completedFuture(tenant.getForeignObject());
    }
    return new UuidFetcher<Tenant>().load(context, IdDataLoaderKey.TENANTS, tenant.getForeignUuid())
        .thenApply(o -> {
          tenant.setForeignObject(o);
          return o;
        });
  }

  @JsonIgnore
  public void setTenantUuid(String tenantUuid) {
    this.tenant = new ForeignObjectHolder<>(tenantUuid);
  }

  @JsonIgnore
  public String getTenantUuid() {
    return tenant.getForeignUuid();
  }

  @GraphQLInputField(name = "tenant")
  public void setTenant(Tenant tenant) {
    this.tenant = new ForeignObjectHolder<>(tenant);
  }

  public Tenant getTenant() {
    return tenant.getForeignObject();
  }

  @GraphQLQuery(name = "currentTenant")
  @AllowUnverifiedUsers
  public CompletableFuture<Tenant> loadCurrentTenant(@GraphQLRootContext GraphQLContext context) {
    if (currentTenant.hasForeignObject()) {
      return CompletableFuture.completedFuture(currentTenant.getForeignObject());
    }
    return new UuidFetcher<Tenant>()
        .load(context, IdDataLoaderKey.TENANTS, currentTenant.getForeignUuid()).thenApply(o -> {
          currentTenant.setForeignObject(o);
          return o;
        });
  }

  @JsonIgnore
  public void setCurrentTenantUuid(String tenantUuid) {
    this.currentTenant = new ForeignObjectHolder<>(tenantUuid);
  }

  @JsonIgnore
  public String getCurrentTenantUuid() {
    return currentTenant.getForeignUuid();
  }

  @JsonIgnore
  public String getVerifiedActiveTenantUuid() {
    return verifiedActiveTenantUuid;
  }

  @JsonIgnore
  public void setVerifiedActiveTenantUuid(String verifiedActiveTenantUuid) {
    this.verifiedActiveTenantUuid = verifiedActiveTenantUuid;
  }

  public void setCurrentTenant(Tenant tenant) {
    this.currentTenant = new ForeignObjectHolder<>(tenant);
  }

  public Tenant getCurrentTenant() {
    return currentTenant.getForeignObject();
  }

  @Override
  @GraphQLQuery(name = "ownerTenant")
  public CompletableFuture<Tenant> loadOwnerTenant(@GraphQLRootContext GraphQLContext context) {
    return WithOwnerTenant.load(context, ownerTenant);
  }

  @Override
  @JsonIgnore
  public void setOwnerTenantUuid(String ownerTenantUuid) {
    this.ownerTenant = new ForeignObjectHolder<>(ownerTenantUuid);
  }

  @Override
  @JsonIgnore
  public String getOwnerTenantUuid() {
    return ownerTenant.getForeignUuid();
  }

  @JsonIgnore
  public Tenant getOwnerTenant() {
    return ownerTenant.getForeignObject();
  }

  @Override
  public boolean allowsUnassignedOwnerTenant() {
    // TP-22: a user without a membership tenant has no owner until they join one
    return Boolean.TRUE.equals(user);
  }

  /**
   * The profile the owning tenant keeps of this person for itself (TP-52); null when the user can't
   * see that. Within it, each field has its own access check.
   */
  @GraphQLQuery(name = "tenantProfile")
  @AllowUnverifiedUsers
  public CompletableFuture<PersonTenantProfile> loadTenantProfile(
      @GraphQLRootContext GraphQLContext context) {
    return PersonalDataAccess.of(context).canSeeTenantProfile(this)
        ? loadTenantProfileUnchecked(context)
        : CompletableFuture.completedFuture(null);
  }

  private CompletableFuture<PersonTenantProfile> loadTenantProfileUnchecked(
      GraphQLContext context) {
    final CompletableFuture<PersonTenantProfile> profile;
    if (tenantProfile != null) {
      profile = CompletableFuture.completedFuture(tenantProfile);
    } else if (uuid == null) {
      profile = CompletableFuture.completedFuture(new PersonTenantProfile());
    } else {
      profile = engine().getPersonTenantProfileDao().getTenantProfiles(context, uuid)
          .thenApply(l -> l.isEmpty() ? new PersonTenantProfile() : l.getFirst());
    }
    return profile.thenApply(o -> {
      o.setPerson(this);
      tenantProfile = o;
      return o;
    });
  }

  public PersonTenantProfile getTenantProfile() {
    return tenantProfile;
  }

  @GraphQLInputField(name = "tenantProfile")
  public void setTenantProfile(PersonTenantProfile tenantProfile) {
    this.tenantProfile = tenantProfile;
  }

  /**
   * The email addresses to contact this person with, one for each network: the one in their tenant
   * profile if the user can see that, or else the public one.
   */
  @GraphQLQuery(name = "contactEmailAddresses")
  @AllowUnverifiedUsers
  public CompletableFuture<List<EmailAddress>> loadContactEmailAddresses(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "network") String network) {
    return PersonalDataAccess.of(context).canSee(this, PersonalData.EMAIL_ADDRESSES)
        ? loadNotificationEmailAddresses(context, network)
        : loadEmailAddresses(context, network);
  }

  /**
   * As {@link #loadContactEmailAddresses}, but for ANET itself to send the person their
   * notifications, so without access checks.
   */
  public CompletableFuture<List<EmailAddress>> loadNotificationEmailAddresses(
      GraphQLContext context, String network) {
    return loadTenantProfileUnchecked(context)
        .thenCompose(profile -> profile.loadEmailAddresses(context, network))
        .thenCombine(loadEmailAddresses(context, network), Person::getOneForEachNetwork);
  }

  @Override
  @JsonIgnore
  public Optional<EmailAddress> getNotificationEmailAddress() {
    return Optional.ofNullable(tenantProfile)
        .flatMap(profile -> findNotificationEmailAddress(profile.getEmailAddresses()))
        .or(super::getNotificationEmailAddress);
  }

  @Override
  public int compareTo(Person o) {
    // Used by Collections.sort() in AdminResource::recentActivities
    return COMPARATOR.compare(this, o);
  }

  @Override
  public String customFieldsKey() {
    return "fields.person.customFields";
  }

  @Override
  public String customSensitiveInformationKey() {
    return "fields.person.customSensitiveInformation";
  }

  @Override
  public boolean equals(Object o) {
    if (!(o instanceof Person)) {
      return false;
    }
    final Person other = (Person) o;
    return super.equals(o) && Objects.equals(uuid, other.getUuid())
        && Objects.equals(other.getFamilyName(), familyName)
        && Objects.equals(other.getGivenName(), givenName)
        && Objects.equals(other.getStatus(), status) && Objects.equals(other.getUser(), user)
        && Objects.equals(other.getPhoneNumber(), phoneNumber)
        && Objects.equals(other.getRank(), rank) && Objects.equals(other.getBiography(), biography)
        && Objects.equals(other.getPendingVerification(), pendingVerification)
        && Objects.equals(other.getCode(), code)
        && (createdAt != null ? createdAt.equals(other.getCreatedAt())
            : (other.getCreatedAt() == null && updatedAt != null)
                ? updatedAt.equals(other.getUpdatedAt())
                : other.getUpdatedAt() == null);
  }

  @Override
  public int hashCode() {
    return Objects.hash(super.hashCode(), uuid, familyName, givenName, status, user, phoneNumber,
        rank, biography, pendingVerification, code, createdAt, updatedAt);
  }

  @Override
  public String toString() {
    // Only use the uuid, no personal information
    return String.format("[uuid:%s]", uuid);
  }

  @Override
  public String getObjectLabel() {
    final List<String> labelParts = Arrays.asList(getRank(), getName());
    return labelParts.stream().filter(s -> !Utils.isEmptyOrNull(s))
        .collect(Collectors.joining(" "));
  }

  public static Person createWithUuid(String uuid) {
    if (uuid == null) {
      return null;
    }
    final Person p = new Person();
    p.setUuid(uuid);
    return p;
  }

  private static boolean nonEmptyPhoneNumber(PhoneNumber pn) {
    return Objects.nonNull(pn) && !Utils.isEmptyOrNull(pn.getDetails());
  }

  private static List<EmailAddress> getOneForEachNetwork(List<EmailAddress> preferred,
      List<EmailAddress> others) {
    final Map<String, EmailAddress> byNetwork = new TreeMap<>();
    Stream.concat(preferred.stream(), others.stream())
        .forEach(ea -> byNetwork.putIfAbsent(ea.getNetwork(), ea));
    return List.copyOf(byNetwork.values());
  }
}
