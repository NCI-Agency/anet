package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.client.AnetBeanList_Person;
import mil.dds.anet.test.client.AuthorizationGroup;
import mil.dds.anet.test.client.AuthorizationGroupInput;
import mil.dds.anet.test.client.AuthorizationGroupRelatedObjectInput;
import mil.dds.anet.test.client.CustomSensitiveInformationInput;
import mil.dds.anet.test.client.EmailAddressInput;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.PersonSearchQueryInput;
import mil.dds.anet.test.client.PersonTenantProfile;
import mil.dds.anet.test.client.PersonTenantProfileInput;
import mil.dds.anet.test.client.PhoneNumberInput;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.client.UserInput;
import mil.dds.anet.utils.Utils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * TP-52: next to the public profile of a person, the owning tenant keeps a profile of them for
 * itself (AC-33).
 */
class PersonTenantProfileTest extends AnetApplicationTest {

  // All of the initial tenant, which owns the people in these tests
  private static final String ADMIN = "mads";
  private static final String PLATFORM_ADMIN = "arthur";
  private static final String SUPERUSER = "andrew";
  private static final String AUTHORIZED = "jim";
  private static final String REGULAR = "erin";
  // Of Department Q
  private static final String OTHER_ADMIN = "quinn";
  private static final String OTHER_AUTHORIZED = "quentin";

  private static final String NETWORK = "Internet";
  private static final List<String> RESTRICTED_FIELDS = List.of("fields.person.emailAddresses",
      "fields.person.phoneNumber", "fields.person.customSensitiveInformation.birthday");

  private static final String PROFILE_FIELDS =
      "biography phoneNumber { type details } emailAddresses { network address }";
  private static final String FIELDS = "{ uuid familyName givenName status user updatedAt "
      + PROFILE_FIELDS + " tenantProfile { " + PROFILE_FIELDS
      + " } users { uuid domainUsername } tenant { uuid } rank gender endOfTourDate code"
      + " country { uuid } customFields pendingVerification"
      + " customSensitiveInformation { uuid customFieldName customFieldValue } }";
  private static final String CONTACT_FIELDS = "{ contactEmailAddresses { network address } }";

  private static final String COMMUNITY_FIELDS = "{ uuid name description status updatedAt }";

  @Autowired
  private AnetObjectEngine engine;

  private final Map<String, List<String>> addedCommunities = new HashMap<>();
  private final Map<String, AuthorizationGroup> createdCommunities = new HashMap<>();
  private final List<Person> createdPeople = new ArrayList<>();

  @BeforeAll
  void setUpCommunities() {
    // An authorized community of Department Q, and one of the initial tenant with a guest
    addAuthorizedCommunity(OTHER_ADMIN, "Department Q contact details");
    addAuthorizedCommunity(ADMIN, "Initial tenant contact details, with a guest");
  }

  @AfterAll
  void cleanUp() {
    // Leave no contact details behind for other tests
    for (final Person created : createdPeople) {
      final PersonInput update = getPersonInput(getPerson(ADMIN, created));
      update.setStatus(Status.INACTIVE);
      update.setPhoneNumber(List.of());
      update.setEmailAddresses(List.of());
      update.setTenantProfile(PersonTenantProfileInput.builder().build());
      update(ADMIN, update);
    }
    createdCommunities.forEach((administrator, community) -> {
      final AuthorizationGroupInput update =
          getAuthorizationGroupInput(withCredentials(administrator,
              t -> queryExecutor.authorizationGroup(COMMUNITY_FIELDS, community.getUuid())));
      update.setAuthorizationGroupRelatedObjects(List.of());
      withCredentials(administrator,
          t -> mutationExecutor.updateAuthorizationGroup("", update, true));
    });
    addedCommunities
        .forEach((field, uuids) -> uuids.forEach(uuid -> getCommunities(field).remove(uuid)));
  }

  @Test
  void testProfilesOfUser() {
    assertProfiles(true);
  }

  @Test
  void testProfilesOfContact() {
    assertProfiles(false);
  }

  // AC-33
  private void assertProfiles(boolean isUser) {
    final Person person = createPerson(isUser);
    // Everybody sees the public profile
    for (final String viewer : List.of(ADMIN, PLATFORM_ADMIN, SUPERUSER, AUTHORIZED, REGULAR,
        OTHER_ADMIN, OTHER_AUTHORIZED)) {
      final Person seen = getPerson(viewer, person);
      assertThat(seen.getBiography()).as(viewer).isEqualTo(person.getBiography());
      assertThat(seen.getPhoneNumber()).as(viewer).hasSize(1);
      assertThat(seen.getEmailAddresses()).as(viewer).hasSize(1);
    }
    // Only the tenant sees its own profile, and only the authorized communities the contact details
    for (final String viewer : List.of(ADMIN, PLATFORM_ADMIN, SUPERUSER, AUTHORIZED)) {
      final PersonTenantProfile seen = getPerson(viewer, person).getTenantProfile();
      assertThat(seen.getBiography()).as(viewer)
          .isEqualTo(person.getTenantProfile().getBiography());
      assertThat(seen.getPhoneNumber()).as(viewer).hasSize(1);
      assertThat(seen.getEmailAddresses()).as(viewer).hasSize(1);
    }
    final PersonTenantProfile seenByRegular = getPerson(REGULAR, person).getTenantProfile();
    assertThat(seenByRegular.getBiography()).isNotNull();
    assertThat(seenByRegular.getPhoneNumber()).isNull();
    assertThat(seenByRegular.getEmailAddresses()).isNull();
    for (final String viewer : List.of(OTHER_ADMIN, OTHER_AUTHORIZED)) {
      assertThat(getPerson(viewer, person).getTenantProfile()).as(viewer).isNull();
    }

    // The other tenant can't change either
    final PersonInput update = getPersonInput(getPerson(OTHER_ADMIN, person));
    update.setPhoneNumber(List.of(phoneNumber("+31-99-999")));
    update.setTenantProfile(PersonTenantProfileInput.builder().build());
    assertRefused(OTHER_ADMIN, update);
    final Person unchanged = getPerson(ADMIN, person);
    assertThat(unchanged.getPhoneNumber()).hasSize(1).first()
        .matches(pn -> pn.getDetails().equals(person.getPhoneNumber().getFirst().getDetails()));
    assertThat(unchanged.getTenantProfile().getPhoneNumber()).hasSize(1);
  }

  @Test
  void testWithoutTenantProfile() {
    final Person person = createPerson(false, p -> p.setTenantProfile(null));
    assertThat(person.getTenantProfile().getBiography()).isNull();
    assertThat(person.getTenantProfile().getPhoneNumber()).isNull();
    assertThat(person.getTenantProfile().getEmailAddresses()).isEmpty();
    assertThat(getPerson(OTHER_ADMIN, person).getTenantProfile()).isNull();
  }

  @Test
  void testUpdateLeavesOutTenantProfile() {
    final Person person = createPerson(false);
    // E.g. a web client that doesn't know about tenant profiles
    final PersonInput update = getPersonInput(person);
    update.setTenantProfile(null);
    update.setPhoneNumber(List.of());
    update(ADMIN, update);
    final Person updated = getPerson(ADMIN, person);
    assertThat(updated.getPhoneNumber()).isNull();
    assertThat(updated.getTenantProfile().getPhoneNumber()).hasSize(1);
    assertThat(updated.getTenantProfile().getEmailAddresses()).hasSize(1);
    assertThat(updated.getTenantProfile().getBiography()).isNotNull();
  }

  @Test
  void testUserEditsBothOfTheirProfiles() {
    final Person self = withCredentials(REGULAR, t -> queryExecutor.me(FIELDS));
    assertThat(self.getPhoneNumber()).isNull();
    assertThat(self.getTenantProfile().getPhoneNumber()).isNotEmpty();
    assertThat(self.getTenantProfile().getEmailAddresses()).isNotEmpty();
    final PersonInput update = getPersonInput(self);
    update.setPhoneNumber(List.of(phoneNumber("+31-11-111")));
    update.getTenantProfile().setBiography("<p>Only for us</p>");
    update(REGULAR, update);
    assertThat(getPerson(OTHER_ADMIN, self).getPhoneNumber()).hasSize(1);
    assertThat(getPerson(OTHER_ADMIN, self).getTenantProfile()).isNull();
    assertThat(getPerson(AUTHORIZED, self).getTenantProfile().getBiography())
        .isEqualTo("<p>Only for us</p>");
    update(REGULAR, getPersonInput(self));
    assertThat(getPerson(OTHER_ADMIN, self).getPhoneNumber()).isNull();
  }

  @Test
  void testBiographyIsSanitized() {
    final Person person = createPerson(false,
        p -> p.getTenantProfile().setBiography("<p>Hi<script>alert(1)</script></p>"));
    assertThat(person.getTenantProfile().getBiography()).isEqualTo("<p>Hi</p>");
  }

  @Test
  void testEmailDomainIsChecked() {
    final PersonInput update = getPersonInput(createPerson(true));
    update.getTenantProfile().setEmailAddresses(List.of(EmailAddressInput.builder()
        .withNetwork(NETWORK).withAddress("someone@notallowed.invalid").build()));
    assertThatThrownBy(
        () -> withCredentials(ADMIN, t -> mutationExecutor.updatePerson("", true, update)))
        .satisfies(e -> assertThat(ExceptionUtils.getThrowableList(e))
            .hasAtLeastOneElementOfType(WebClientResponseException.BadRequest.class));
  }

  @Test
  void testContactEmailAddresses() {
    final Person person = createPerson(false);
    final String publicAddress = person.getEmailAddresses().getFirst().getAddress();
    final String tenantAddress =
        person.getTenantProfile().getEmailAddresses().getFirst().getAddress();
    for (final String viewer : List.of(ADMIN, AUTHORIZED)) {
      assertContactEmailAddress(viewer, person, tenantAddress);
    }
    for (final String viewer : List.of(REGULAR, OTHER_ADMIN)) {
      assertContactEmailAddress(viewer, person, publicAddress);
    }
    // ANET itself uses that of the tenant, or else the public one
    assertThat(getNotificationEmailAddress(person)).isEqualTo(tenantAddress);
    final PersonInput update = getPersonInput(person);
    update.getTenantProfile().setEmailAddresses(List.of());
    update(ADMIN, update);
    assertContactEmailAddress(ADMIN, person, publicAddress);
    assertThat(getNotificationEmailAddress(person)).isEqualTo(publicAddress);
  }

  private void assertContactEmailAddress(String username, Person person, String address) {
    final Person seen =
        withCredentials(username, t -> queryExecutor.person(CONTACT_FIELDS, person.getUuid()));
    assertThat(seen.getContactEmailAddresses()).as(username).hasSize(1).first()
        .matches(ea -> NETWORK.equals(ea.getNetwork()) && address.equals(ea.getAddress()));
  }

  private String getNotificationEmailAddress(Person person) {
    final mil.dds.anet.beans.Person loaded = engine.getPersonDao().getByUuid(person.getUuid());
    return loaded.loadNotificationEmailAddresses(engine.getContext(), NETWORK).join().getFirst()
        .getAddress();
  }

  @Test
  void testTenantProfileMovesAlong() {
    final Person person = createPerson(false);
    final String ownTenantUuid =
        withCredentials(ADMIN, t -> queryExecutor.me(FIELDS)).getTenant().getUuid();
    final String otherTenantUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(FIELDS)).getTenant().getUuid();
    try {
      setOwner(person, otherTenantUuid);
      assertThat(getPerson(OTHER_ADMIN, person).getTenantProfile().getPhoneNumber()).hasSize(1);
      assertThat(getPerson(ADMIN, person).getTenantProfile()).isNull();
    } finally {
      setOwner(person, ownTenantUuid);
    }
  }

  private void setOwner(Person person, String tenantUuid) {
    final var tenantDao = engine.getTenantDao();
    tenantDao.movePersonToTenant(engine.getPersonDao().getByUuid(person.getUuid()),
        tenantDao.getByUuid(tenantUuid),
        tenantDao.getMembershipMovePreview(person.getUuid(), tenantUuid).getAcknowledgement());
  }

  @Test
  void testSearchDoesNotDiscloseTenantProfile() {
    final Person person = createPerson(false, p -> {
      p.setBiography(null);
      p.setPhoneNumber(List.of());
      p.setEmailAddresses(List.of());
    });
    refreshSearchIndex();
    final PersonTenantProfile profile = person.getTenantProfile();
    final String phoneNumber = profile.getPhoneNumber().getFirst().getDetails();
    final String address = profile.getEmailAddresses().getFirst().getAddress();
    final String biographyWord = getBiographyWord(profile);

    // By name, everybody finds them
    for (final String searcher : List.of(ADMIN, REGULAR, OTHER_ADMIN, OTHER_AUTHORIZED)) {
      assertFinds(searcher, person, person.getFamilyName(), true);
    }
    // By phone number or email address, only those who may see these
    for (final String text : List.of(phoneNumber, address,
        person.getFamilyName() + " " + address)) {
      // The superuser may edit them, as they have no position
      for (final String searcher : List.of(ADMIN, PLATFORM_ADMIN, SUPERUSER, AUTHORIZED)) {
        assertFinds(searcher, person, text, true);
      }
      for (final String searcher : List.of(REGULAR, OTHER_ADMIN, OTHER_AUTHORIZED)) {
        assertFinds(searcher, person, text, false);
      }
    }
    assertFinds(REGULAR, person, biographyWord, true);
    assertFinds(OTHER_ADMIN, person, biographyWord, false);

    // Nor do the filters tell
    final PersonSearchQueryInput withAddress = PersonSearchQueryInput.builder()
        .withText(person.getFamilyName()).withEmailNetwork(NETWORK).build();
    assertFinds(AUTHORIZED, person, withAddress, true);
    assertFinds(REGULAR, person, withAddress, false);
    assertFinds(OTHER_ADMIN, person, withAddress, false);
    final PersonSearchQueryInput withBiography = PersonSearchQueryInput.builder()
        .withText(person.getFamilyName()).withHasBiography(true).build();
    assertFinds(REGULAR, person, withBiography, true);
    assertFinds(OTHER_ADMIN, person, withBiography, false);
    withBiography.setHasBiography(false);
    assertFinds(REGULAR, person, withBiography, false);
    assertFinds(OTHER_ADMIN, person, withBiography, true);

    // Once public, everybody finds them
    final PersonInput update = getPersonInput(person);
    update.setBiography(update.getTenantProfile().getBiography());
    update.setPhoneNumber(update.getTenantProfile().getPhoneNumber());
    update.setEmailAddresses(update.getTenantProfile().getEmailAddresses());
    update.setTenantProfile(PersonTenantProfileInput.builder().build());
    update(ADMIN, update);
    refreshSearchIndex();
    for (final String text : List.of(phoneNumber, address, biographyWord)) {
      for (final String searcher : List.of(ADMIN, REGULAR, OTHER_ADMIN, OTHER_AUTHORIZED)) {
        assertFinds(searcher, person, text, true);
      }
    }
    assertFinds(OTHER_ADMIN, person, withAddress, true);
  }

  @Test
  void testUserFindsThemselves() {
    final Person self = withCredentials(REGULAR, t -> queryExecutor.me(FIELDS));
    refreshSearchIndex();
    final String phoneNumber = self.getTenantProfile().getPhoneNumber().getFirst().getDetails();
    assertFinds(REGULAR, self, phoneNumber, true);
    assertFinds(OTHER_ADMIN, self, phoneNumber, false);
  }

  @Test
  void testSensitiveInformationStaysInTenant() {
    final String birthday = "{\"birthday\":\"1990-01-01T00:00:00.000Z\"}";
    final Person person = createPerson(false, p -> p.setCustomSensitiveInformation(List.of()));
    final PersonInput update = getPersonInput(getPerson(PLATFORM_ADMIN, person));
    update.setCustomSensitiveInformation(List.of(CustomSensitiveInformationInput.builder()
        .withCustomFieldName("birthday").withCustomFieldValue(birthday).build()));
    // The guest community has the administrator as well
    update(ADMIN, update);
    assertThat(getPerson(ADMIN, person).getCustomSensitiveInformation()).hasSize(1);
    // A guest in a community of the owning tenant still is of another tenant
    assertThat(getPerson(OTHER_AUTHORIZED, person).getCustomSensitiveInformation()).isEmpty();
  }

  @Test
  void testMerge() {
    final Person winner = createPerson(false);
    final Person loser = createPerson(false);
    final PersonInput merged = getPersonInput(winner);
    merged.setTenantProfile(getPersonInput(loser).getTenantProfile());
    merge(loser, merged);
    final Person seen = getPerson(OTHER_ADMIN, winner);
    assertThat(seen.getEmailAddresses()).hasSize(1);
    assertThat(seen.getTenantProfile()).isNull();
    assertThat(getPerson(ADMIN, winner).getTenantProfile().getBiography())
        .isEqualTo(loser.getTenantProfile().getBiography());

    // Left out, the winner keeps its own
    final Person otherLoser = createPerson(false);
    final PersonInput withoutProfile = getPersonInput(getPerson(ADMIN, winner));
    withoutProfile.setTenantProfile(null);
    merge(otherLoser, withoutProfile);
    final PersonTenantProfile kept = getPerson(ADMIN, winner).getTenantProfile();
    assertThat(kept.getBiography()).isEqualTo(loser.getTenantProfile().getBiography());
    assertThat(kept.getEmailAddresses()).hasSize(1);
  }

  private void merge(Person loser, PersonInput winner) {
    final Integer nrUpdated = withCredentials(ADMIN,
        t -> mutationExecutor.mergePeople("", loser.getUuid(), true, winner));
    assertThat(nrUpdated).isOne();
    createdPeople.removeIf(p -> p.getUuid().equals(loser.getUuid()));
  }

  private Person createPerson(boolean isUser) {
    return createPerson(isUser, p -> {
    });
  }

  private Person createPerson(boolean isUser, Consumer<PersonInput> settings) {
    final String word = getRandomWord();
    final PersonInput input = PersonInput.builder().withFamilyName("Profile" + word)
        .withGivenName("Test").withStatus(Status.ACTIVE).withUser(isUser)
        .withPendingVerification(false).withBiography(getRandomBiography())
        .withPhoneNumber(List.of(getRandomPhoneNumber()))
        .withEmailAddresses(List.of(getRandomEmailAddress()))
        .withTenantProfile(PersonTenantProfileInput.builder().withBiography(getRandomBiography())
            .withPhoneNumber(List.of(getRandomPhoneNumber()))
            .withEmailAddresses(List.of(getRandomEmailAddress())).build())
        .build();
    if (isUser) {
      input.setUsers(List.of(UserInput.builder().withDomainUsername("profile" + word).build()));
    }
    settings.accept(input);
    final Person created =
        withCredentials(ADMIN, t -> mutationExecutor.createPerson("{ uuid }", input));
    createdPeople.add(created);
    return getPerson(ADMIN, created);
  }

  private static String getRandomBiography() {
    return "<p>Plays the " + getRandomWord() + "</p>";
  }

  private static PhoneNumberInput getRandomPhoneNumber() {
    return phoneNumber("555" + System.nanoTime());
  }

  private static EmailAddressInput getRandomEmailAddress() {
    return EmailAddressInput.builder().withNetwork(NETWORK)
        .withAddress(getRandomWord() + "@example.com").build();
  }

  private static String getRandomWord() {
    return UUID.randomUUID().toString().replaceAll("[^a-z]", "") + "x"
        + Long.toString(System.nanoTime(), 36);
  }

  private static String getBiographyWord(PersonTenantProfile profile) {
    return profile.getBiography().replaceAll("</?p>", "").replace("Plays the ", "");
  }

  private static PhoneNumberInput phoneNumber(String details) {
    return PhoneNumberInput.builder().withType("Work").withDetails(details).build();
  }

  private Person getPerson(String username, Person person) {
    return withCredentials(username, t -> queryExecutor.person(FIELDS, person.getUuid()));
  }

  private void update(String username, PersonInput person) {
    final Integer nrUpdated =
        withCredentials(username, t -> mutationExecutor.updatePerson("", true, person));
    assertThat(nrUpdated).isOne();
  }

  private void assertRefused(String username, PersonInput person) {
    assertThatThrownBy(
        () -> withCredentials(username, t -> mutationExecutor.updatePerson("", true, person)))
        .satisfies(e -> assertThat(ExceptionUtils.getThrowableList(e))
            .hasAtLeastOneElementOfType(WebClientResponseException.Forbidden.class));
  }

  private void assertFinds(String username, Person person, String text, boolean expected) {
    assertFinds(username, person, PersonSearchQueryInput.builder().withText(text).build(),
        expected);
  }

  private void assertFinds(String username, Person person, PersonSearchQueryInput query,
      boolean expected) {
    final List<String> found =
        withCredentials(username, t -> queryExecutor.personList(getListFields("{ uuid }"), query))
            .getList().stream().map(Person::getUuid).toList();
    assertThat(found.contains(person.getUuid())).as("%s searches for %s", username, query)
        .isEqualTo(expected);
  }

  private void refreshSearchIndex() {
    adminDao.updateMaterializedView("mv_lts_people");
    adminDao.updateMaterializedView("mv_fts_people");
    adminDao.updateMaterializedView("mv_lts_personTenantProfiles");
    adminDao.updateMaterializedView("mv_fts_personTenantProfiles");
  }

  private void addAuthorizedCommunity(String administrator, String name) {
    final List<AuthorizationGroupRelatedObjectInput> members = List
        .of(administrator, OTHER_AUTHORIZED).stream()
        .map(username -> withCredentials(username, t -> queryExecutor.me("{ uuid }")))
        .map(p -> AuthorizationGroupRelatedObjectInput.builder()
            .withRelatedObjectType(PersonDao.TABLE_NAME).withRelatedObjectUuid(p.getUuid()).build())
        .toList();
    final AuthorizationGroup community = withCredentials(administrator,
        t -> mutationExecutor.createAuthorizationGroup("{ uuid }",
            AuthorizationGroupInput.builder().withName(name).withStatus(Status.ACTIVE)
                .withAuthorizationGroupRelatedObjects(members).build()));
    assertThat(community.getUuid()).isNotNull();
    createdCommunities.put(administrator, community);
    for (final String field : RESTRICTED_FIELDS) {
      getCommunities(field).add(community.getUuid());
      addedCommunities.computeIfAbsent(field, f -> new ArrayList<>()).add(community.getUuid());
    }
  }

  @SuppressWarnings("unchecked")
  private List<String> getCommunities(String field) {
    final List<String> uuids =
        (List<String>) dict.getDictionaryEntry(field + ".authorizationGroupUuids");
    assertThat(Utils.isEmptyOrNull(uuids)).isFalse();
    return uuids;
  }
}
