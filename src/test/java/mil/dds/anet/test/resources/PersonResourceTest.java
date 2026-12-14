package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;

import java.text.Collator;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mil.dds.anet.database.CustomSensitiveInformationDao;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.client.AnetBeanList_Organization;
import mil.dds.anet.test.client.AnetBeanList_Person;
import mil.dds.anet.test.client.AnetBeanList_Position;
import mil.dds.anet.test.client.AssessmentSearchQueryInput;
import mil.dds.anet.test.client.CustomSensitiveInformation;
import mil.dds.anet.test.client.CustomSensitiveInformationInput;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.OrganizationSearchQueryInput;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.PersonPositionHistory;
import mil.dds.anet.test.client.PersonPositionHistoryInput;
import mil.dds.anet.test.client.PersonPreferenceInput;
import mil.dds.anet.test.client.PersonSearchQueryInput;
import mil.dds.anet.test.client.PersonSearchSortBy;
import mil.dds.anet.test.client.PhoneNumber;
import mil.dds.anet.test.client.PhoneNumberInput;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionInput;
import mil.dds.anet.test.client.PositionRole;
import mil.dds.anet.test.client.PositionSearchQueryInput;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.RecurseStrategy;
import mil.dds.anet.test.client.SortOrder;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.client.UserInput;
import mil.dds.anet.test.utils.UtilsTest;
import mil.dds.anet.utils.DaoUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.reactive.function.client.WebClientResponseException;

public class PersonResourceTest extends AnetApplicationTest {

  private static final String BIRTHDAY_FIELD = "birthday";
  private static final String POLITICAL_POSITION_FIELD = "politicalPosition";
  // A member of the community protecting politicalPosition
  private static final String SENSITIVE_USER = "bob";
  private static final String _EMAIL_ADDRESSES_FIELDS = "emailAddresses { network address }";
  private static final String _CUSTOM_SENSITIVE_INFORMATION_FIELDS =
      "customSensitiveInformation { uuid customFieldName customFieldValue"
          + " relatedObjectType relatedObjectUuid createdAt updatedAt }";
  private static final String _POSITION_FIELDS =
      String.format("uuid updatedAt name code type role status organization { uuid } %1$s",
          _EMAIL_ADDRESSES_FIELDS);
  private static final String _PERSON_FIELDS =
      String.format("uuid familyName givenName status user phoneNumber { type details }"
          + " rank biography obsoleteCountry tenantProfile { biography phoneNumber { type details } emailAddresses { network address } }"
          + " country { uuid name } code gender endOfTourDate"
          + " users { uuid domainUsername } pendingVerification createdAt updatedAt"
          + " preferences { value } customFields %1$s", _EMAIL_ADDRESSES_FIELDS);
  public static final String PERSON_FIELDS_ONLY_HISTORY =
      "{ uuid previousPositions { startTime endTime position { uuid } } }";
  public static final String POSITION_FIELDS = String.format("{ %s person { %s } %s }",
      _POSITION_FIELDS, _PERSON_FIELDS, _CUSTOM_SENSITIVE_INFORMATION_FIELDS);
  public static final String FIELDS = String.format(
      "{ %s position { %s } attachments %s %s tenant { uuid name } ownerTenant { uuid name } }",
      _PERSON_FIELDS, _POSITION_FIELDS, AttachmentResourceTest.ATTACHMENT_FIELDS,
      _CUSTOM_SENSITIVE_INFORMATION_FIELDS);
  public static final String PREFERENCES_FIELDS = "{ uuid name }";

  @Autowired
  private CustomSensitiveInformationDao customSensitiveInformationDao;

  @Test
  void testCreatePerson() {
    final UserInput newUserInput =
        UserInput.builder().withDomainUsername("testCreatePerson").build();
    final PersonInput newPersonInput = PersonInput.builder()
        .withFamilyName("testCreatePerson Person").withStatus(Status.ACTIVE)
        // set user/users
        .withUser(true).withUsers(List.of(newUserInput))
        .withTenant(getTenantInput(admin.getTenant()))
        // set HTML of biography
        .withBiography(UtilsTest.getCombinedHtmlTestCase().getInput())
        // set JSON of customFields
        .withCustomFields(UtilsTest.getCombinedJsonTestCase().getInput()).withGender("Female")
        .withCode("123456")
        .withEndOfTourDate(
            ZonedDateTime.of(2020, 4, 1, 0, 0, 0, 0, DaoUtils.getServerNativeZoneId()).toInstant())
        .build();
    final Person newPerson =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, newPersonInput));
    assertThat(newPerson).isNotNull();
    assertThat(newPerson.getUuid()).isNotNull();
    assertThat(newPerson.getFamilyName()).isEqualTo("testCreatePerson Person");
    // check that admin can set user/domainUsername
    assertThat(newPerson.getUser()).isTrue();
    assertThat(getDomainUsername(newPerson)).isEqualTo("testCreatePerson");
    // check that HTML of biography is sanitized after create
    assertThat(newPerson.getBiography()).isEqualTo(UtilsTest.getCombinedHtmlTestCase().getOutput());
    if (dict.getDictionaryEntry("fields.person.customFields") != null) {
      // check that JSON of customFields is sanitized after create
      assertJsonEquals(UtilsTest.getCombinedJsonTestCase().getOutput(),
          newPerson.getCustomFields());
    }

    final PersonInput updatedNewPersonInput = getPersonInput(newPerson);
    updatedNewPersonInput.setFamilyName("testCreatePerson updated name");
    updatedNewPersonInput.setCode("A123456");

    // update domainUsername
    updatedNewPersonInput.setFamilyName("testCreatePersonUpdated");
    // update HTML of biography
    updatedNewPersonInput.setBiography(UtilsTest.getCombinedHtmlTestCase().getInput());
    // update JSON of customFields
    updatedNewPersonInput.setCustomFields(UtilsTest.getCombinedJsonTestCase().getInput());

    Integer nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.updatePerson("", false, updatedNewPersonInput));
    assertThat(nrUpdated).isEqualTo(1);

    final Person updatedNewPerson = withCredentials(jackUser,
        t -> queryExecutor.person(FIELDS, updatedNewPersonInput.getUuid()));
    assertThat(updatedNewPerson.getFamilyName()).isEqualTo(updatedNewPersonInput.getFamilyName());
    assertThat(updatedNewPerson.getCode()).isEqualTo(updatedNewPersonInput.getCode());
    // check that admin can update domainUsername
    assertThat(getDomainUsername(updatedNewPerson))
        .isEqualTo(getDomainUsername(updatedNewPersonInput));
    // check that HTML of biography is sanitized after update
    assertThat(updatedNewPerson.getBiography())
        .isEqualTo(UtilsTest.getCombinedHtmlTestCase().getOutput());
    if (dict.getDictionaryEntry("fields.person.customFields") != null) {
      // check that JSON of customFields is sanitized after update
      assertJsonEquals(UtilsTest.getCombinedJsonTestCase().getOutput(),
          updatedNewPerson.getCustomFields());
    }

    // Test creating a person
    final OrganizationSearchQueryInput query =
        OrganizationSearchQueryInput.builder().withText("EF 6").build();
    final AnetBeanList_Organization orgs = withCredentials(jackUser,
        t -> queryExecutor.organizationList(getListFields("{ uuid shortName }"), query));
    assertThat(orgs.getList()).isNotEmpty();
    Organization org = orgs.getList().stream()
        .filter(o -> o.getShortName().equalsIgnoreCase("EF 6")).findFirst().get();

    final UserInput newUser2Input =
        UserInput.builder().withDomainUsername("testcreateperson").build();
    final PersonInput newPerson2Input = PersonInput.builder().withFamilyName("Namey McNameface")
        .withStatus(Status.ACTIVE).withUser(true).withUsers(List.of(newUser2Input))
        .withTenant(getTenantInput(admin.getTenant())).build();
    final Person newPerson2 =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, newPerson2Input));
    assertThat(newPerson2).isNotNull();
    assertThat(newPerson2.getUuid()).isNotNull();

    // Create a new position
    final PositionInput newPosInput =
        PositionInput.builder().withType(PositionType.REGULAR).withRole(PositionRole.MEMBER)
            .withName("Test Position").withOrganization(getOrganizationInput(org))
            .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position newPos = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, newPosInput));
    assertThat(newPos).isNotNull();
    assertThat(newPos.getUuid()).isNotNull();

    // Put the person in this position
    final Integer nrAssigned = withCredentials(adminUser, t -> mutationExecutor
        .putPersonInPosition("", getPersonInput(newPerson2), null, true, newPos.getUuid()));
    assertThat(nrAssigned).isOne();

    // Ensure that the position contains the person
    final Position assignedPos =
        withCredentials(adminUser, t -> queryExecutor.position(POSITION_FIELDS, newPos.getUuid()));
    final Person returnedPerson = assignedPos.getPerson();
    assertThat(returnedPerson).isNotNull();
    assertThat(returnedPerson.getUuid()).isEqualTo(newPerson2.getUuid());

    // Ensure that the person is assigned to this position.
    final Person assignedPerson =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, newPerson2.getUuid()));
    assertThat(assignedPerson.getPosition()).isNotNull();
    assertThat(assignedPerson.getPosition().getUuid()).isEqualTo(newPos.getUuid());

    // Change this person w/ a new position, and ensure it gets changed.
    final PositionInput newPos2Input =
        PositionInput.builder().withType(PositionType.SUPERUSER).withRole(PositionRole.MEMBER)
            .withName("A Second Test Position").withOrganization(getOrganizationInput(org))
            .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position newPos2 = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, newPos2Input));
    assertThat(newPos2).isNotNull();
    assertThat(newPos2.getUuid()).isNotNull();

    // A person cannot change their own position
    try {
      withCredentials(getDomainUsername(newPerson2), t -> mutationExecutor.putPersonInPosition("",
          getPersonInput(newPerson2), newPos.getUuid(), true, newPos2.getUuid()));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }

    nrUpdated = withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(newPerson2), newPos.getUuid(), true, newPos2.getUuid()));
    assertThat(nrUpdated).isEqualTo(1);

    final Person retPerson =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, newPerson2.getUuid()));
    assertThat(retPerson).isNotNull();
    assertThat(retPerson.getPosition()).isNotNull();
    assertThat(retPerson.getPosition().getUuid()).isEqualTo(newPos2.getUuid());

    // Now newPerson2 who is a superuser, should NOT be able to edit newPerson
    // Because they are not in newPerson2's organization.
    try {
      withCredentials(getDomainUsername(newPerson2),
          t -> mutationExecutor.updatePerson("", false, getPersonInput(updatedNewPerson)));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }

    // Add some scary HTML to newPerson2's profile and ensure it gets stripped out.
    retPerson.setBiography(
        "<b>Hello world</b>.  I like script tags! <script>window.alert('hello world')</script>");
    nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.updatePerson("", false, getPersonInput(retPerson)));
    assertThat(nrUpdated).isEqualTo(1);

    final Person updatedRetPerson =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, retPerson.getUuid()));
    assertThat(updatedRetPerson.getBiography()).contains("<b>Hello world</b>");
    assertThat(updatedRetPerson.getBiography()).doesNotContain("<script>window.alert");
  }

  @Test
  void searchPerson() {
    final PersonSearchQueryInput query1 = PersonSearchQueryInput.builder().withText("bob").build();

    AnetBeanList_Person searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    assertThat(searchResults.getTotalCount()).isPositive();
    assertThat(searchResults.getList().stream().filter(p -> p.getFamilyName().equals("Bobtown"))
        .findFirst()).isNotEmpty();

    final OrganizationSearchQueryInput queryOrgs =
        OrganizationSearchQueryInput.builder().withText("EF 1").build();
    final AnetBeanList_Organization orgs = withCredentials(jackUser,
        t -> queryExecutor.organizationList(getListFields("{ uuid shortName }"), queryOrgs));
    assertThat(orgs.getList()).isNotEmpty();
    Organization org = orgs.getList().stream()
        .filter(o -> o.getShortName().equalsIgnoreCase("EF 1.1")).findFirst().get();

    query1.setText(null);
    query1.setOrgUuid(List.of(org.getUuid()));
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    assertThat(searchResults.getList()).isNotEmpty();

    query1.setOrgUuid(null);
    query1.setStatus(Status.INACTIVE);
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    assertThat(searchResults.getList()).isNotEmpty();
    assertThat(
        searchResults.getList().stream().filter(p -> p.getStatus() == Status.INACTIVE).count())
        .isEqualTo(searchResults.getList().size());

    // Search with children orgs
    org = orgs.getList().stream().filter(o -> o.getShortName().equalsIgnoreCase("EF 1")).findFirst()
        .get();
    query1.setStatus(null);
    query1.setOrgUuid(List.of(org.getUuid()));
    // First don't include child orgs and then increase the scope and verify results increase.
    final AnetBeanList_Person parentOnlyResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));

    query1.setOrgRecurseStrategy(RecurseStrategy.CHILDREN);
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    assertThat(searchResults.getList()).isNotEmpty();
    final Set<String> srUuids =
        searchResults.getList().stream().map(Person::getUuid).collect(Collectors.toSet());
    final Set<String> poUuids =
        parentOnlyResults.getList().stream().map(Person::getUuid).collect(Collectors.toSet());
    assertThat(srUuids).containsAll(poUuids);

    query1.setOrgRecurseStrategy(RecurseStrategy.CHILDREN);
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    assertThat(searchResults.getList()).isNotEmpty();

    query1.setOrgUuid(null);
    query1.setText(null);
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    assertThat(searchResults.getList()).hasSizeGreaterThan(1);

    query1.setText("e");
    query1.setSortBy(PersonSearchSortBy.NAME);
    query1.setSortOrder(SortOrder.DESC);
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query1));
    final Collator collator = Collator.getInstance();
    collator.setStrength(Collator.PRIMARY);
    String prevName = null;
    for (final Person p : searchResults.getList()) {
      if (prevName != null) {
        assertThat(collator.compare(p.getFamilyName(), prevName)).isNotPositive();
      }
      prevName = p.getFamilyName();
    }

    // Search for a person with the name "A Dvisor"
    final PersonSearchQueryInput query2 =
        PersonSearchQueryInput.builder().withText("Dvisor").build();
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query2));
    long matchCount =
        searchResults.getList().stream().filter(p -> p.getFamilyName().equals("Dvisor")).count();
    assertThat(matchCount).isEqualTo(1);

    // Search for same person from an autocomplete box.
    query2.setText("Dvisor*");
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query2));
    matchCount =
        searchResults.getList().stream().filter(p -> p.getFamilyName().equals("Dvisor")).count();
    assertThat(matchCount).isEqualTo(1);


    // Search by email address
    query2.setText("jack@example.com");
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query2));
    matchCount = searchResults.getList().stream()
        .filter(p -> p.getTenantProfile() != null && p.getTenantProfile().getEmailAddresses()
            .stream().anyMatch(ea -> "jack@example.com".equals(ea.getAddress())))
        .count();
    assertThat(matchCount).isEqualTo(1);

    // Search by phone number digits
    query2.setText("123");
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query2));
    matchCount =
        searchResults.getList().stream().filter(p -> p.getFamilyName().equals("Jackson")).count();
    assertThat(matchCount).isEqualTo(1);

    // Search for persons with biography filled
    final PersonSearchQueryInput query3 =
        PersonSearchQueryInput.builder().withHasBiography(true).build();
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query3));
    assertThat(searchResults.getList()).isNotEmpty();

    // Search for persons with empty biography
    final PersonSearchQueryInput query4 =
        PersonSearchQueryInput.builder().withHasBiography(false).build();
    searchResults =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), query4));
    assertThat(searchResults.getList()).isNotEmpty();
  }

  @Test
  void testPersonPhoneNumbers() {
    // Seed people with no phone stay null; migrated numbers use dictionary labels
    final Person arthur =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, admin.getUuid()));
    assertThat(arthur.getPhoneNumber()).isNull();

    final String erinUuid = "df9c7381-56ac-4bc5-8e24-ec524bccd7e9";
    final Person erin = withCredentials(adminUser, t -> queryExecutor.person(FIELDS, erinUuid));
    assertThat(erin.getPhoneNumber()).isNull();
    assertThat(erin.getTenantProfile().getPhoneNumber())
        .extracting(PhoneNumber::getType, PhoneNumber::getDetails)
        .containsExactly(tuple("Work", "+9-23-2323-2323"));

    // Create a person with dictionary types plus a custom type; empty details are dropped
    final PersonInput personInput =
        PersonInput.builder().withFamilyName("PhoneNumbers Test").withStatus(Status.ACTIVE)
            .withPhoneNumber(List.of(
                PhoneNumberInput.builder().withType("Mobile").withDetails("+31 6 12345678").build(),
                PhoneNumberInput.builder().withType("Work").withDetails("+1-555-0100").build(),
                PhoneNumberInput.builder().withType("Home").withDetails("+44 20 7946 0958").build(),
                PhoneNumberInput.builder().withType("Work").withDetails("  ").build()))
            .build();
    final Person created =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, personInput));
    assertThat(created).isNotNull();
    assertThat(created.getPhoneNumber()).extracting(PhoneNumber::getType, PhoneNumber::getDetails)
        .containsExactly(tuple("Mobile", "+31 6 12345678"), tuple("Work", "+1-555-0100"),
            tuple("Home", "+44 20 7946 0958"));

    // Empty list is stored as null
    final PersonInput clearInput = getPersonInput(created);
    clearInput.setPhoneNumber(List.of());
    final Integer nrUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updatePerson("", false, clearInput));
    assertThat(nrUpdated).isOne();
    final Person cleared =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, created.getUuid()));
    assertThat(cleared.getPhoneNumber()).isNull();
  }

  @ParameterizedTest
  @EnumSource(value = PositionType.class)
  void searchUsersByPositionType(PositionType positionType) {
    final PersonSearchQueryInput query = PersonSearchQueryInput.builder().withPageSize(0)
        .withPositionType(List.of(positionType)).build();
    final AnetBeanList_Person people =
        withCredentials(adminUser, t -> queryExecutor.personList(getListFields(FIELDS), query));
    assertThat(people).isNotNull();
    assertThat(people.getList()).isNotEmpty()
        .allMatch(p -> p.getPosition().getType() == positionType);
  }

  @Test
  void searchAssessmentsTestForInterlocutorOndemandScreeningAndVetting() {
    // These have all expired!
    final String assessmentKey = "interlocutorOndemandScreeningAndVetting";
    searchForAssessments(assessmentKey, null, List.of());
    searchForAssessments(assessmentKey, Map.of("question1", List.of("fail1")), List.of());
    searchForAssessments(assessmentKey, Map.of("question1", List.of("fail2")), List.of());
    searchForAssessments(assessmentKey, Map.of("question1", List.of("fail3")), List.of());
  }

  private void searchForAssessments(final String key, final Map<?, ?> filters,
      final List<String> matchingNames) {
    final AssessmentSearchQueryInput aq = AssessmentSearchQueryInput.builder().withKey(key)
        .withFilters(filters == null ? null : new HashMap<>(filters)).build();
    final PersonSearchQueryInput q = PersonSearchQueryInput.builder().withAssessment(aq).build();
    final AnetBeanList_Person results =
        withCredentials(jackUser, t -> queryExecutor.personList(getListFields(FIELDS), q));
    assertThat(results.getList()).map(Person::getFamilyName).hasSameElementsAs(matchingNames);
  }

  @Test
  void testInactivatePerson() {
    final OrganizationSearchQueryInput query =
        OrganizationSearchQueryInput.builder().withText("EF 6").build();
    final AnetBeanList_Organization orgs = withCredentials(jackUser,
        t -> queryExecutor.organizationList(getListFields("{ uuid shortName }"), query));
    assertThat(orgs.getList()).isNotEmpty();
    final Organization org = orgs.getList().stream()
        .filter(o -> o.getShortName().equalsIgnoreCase("EF 6")).findFirst().get();
    assertThat(org.getUuid()).isNotNull();

    final PositionInput newPrimaryPositionInput = PositionInput.builder()
        .withType(PositionType.REGULAR).withRole(PositionRole.MEMBER)
        .withName(
            "A Test Position created by PersonResourceTest for testing primary position de-assigment")
        .withOrganization(getOrganizationInput(org))
        .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position newPrimaryPosition = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, newPrimaryPositionInput));
    assertThat(newPrimaryPosition).isNotNull();
    assertThat(newPrimaryPosition.getUuid()).isNotNull();

    final UserInput newUserInput =
        UserInput.builder().withDomainUsername("namey_" + Instant.now().toEpochMilli()).build();
    final PersonInput newPersonInput = PersonInput.builder().withFamilyName("Namey McNameface")
        .withStatus(Status.ACTIVE).withUser(true).withUsers(List.of(newUserInput))
        .withTenant(getTenantInput(admin.getTenant())).build();
    final Person newUserForTestInactivation =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, newPersonInput));
    assertThat(newUserForTestInactivation).isNotNull();
    assertThat(newUserForTestInactivation.getUuid()).isNotNull();
    assertThat(newUserForTestInactivation.getStatus()).isEqualTo(Status.ACTIVE);
    assertThat(getDomainUsername(newUserForTestInactivation))
        .isEqualTo(getDomainUsername(newPersonInput));
    assertThat(newUserForTestInactivation.getUser()).isEqualTo(newPersonInput.getUser());

    // Put the person in this position
    final Integer nrAssigned =
        withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
            getPersonInput(newUserForTestInactivation), null, true, newPrimaryPosition.getUuid()));
    assertThat(nrAssigned).isOne();
    // Give him also additional position to make sure he is removed from it too
    final PositionInput newNonPrimaryPositionInput = PositionInput.builder().withName(
        "A Test Position created by PersonResourceTest for testing non primary position de-assigment")
        .withType(PositionType.REGULAR).withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE)
        .withOrganization(getOrganizationInput(org))
        .withLocation(getLocationInput(getGeneralHospital())).build();

    final Position newNonPrimaryPosition = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, newNonPrimaryPositionInput));
    Integer nrUpdated = withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(newUserForTestInactivation), null, false, newNonPrimaryPosition.getUuid()));
    assertThat(nrUpdated).isEqualTo(1);

    newUserForTestInactivation.setStatus(Status.INACTIVE);
    nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.updatePerson("", false, getPersonInput(newUserForTestInactivation)));
    assertThat(nrUpdated).isEqualTo(1);

    final Person updateNewUserForTestInactivation = withCredentials(adminUser,
        t -> queryExecutor.person(FIELDS, newUserForTestInactivation.getUuid()));
    assertThat(updateNewUserForTestInactivation.getStatus()).isEqualTo(Status.INACTIVE);
    assertThat(getDomainUsername(updateNewUserForTestInactivation))
        .isEqualTo(getDomainUsername(newUserForTestInactivation));
    assertThat(updateNewUserForTestInactivation.getUser())
        .isEqualTo(newUserForTestInactivation.getUser());
    assertThat(updateNewUserForTestInactivation.getPosition()).isNull();
    assertThat(updateNewUserForTestInactivation.getAdditionalPositions()).isNull();
    // Get the positions and make sure currentPersonUuid = null
    final Position updatedNewPrimaryPosition = withCredentials(adminUser,
        t -> queryExecutor.position(POSITION_FIELDS, newPrimaryPosition.getUuid()));
    assertThat(updatedNewPrimaryPosition.getPerson()).isNull();
    final Position updatedNewNonPrimaryPosition = withCredentials(adminUser,
        t -> queryExecutor.position(POSITION_FIELDS, newNonPrimaryPosition.getUuid()));
    assertThat(updatedNewNonPrimaryPosition.getPerson()).isNull();

    // Now test with somebody who only has additional position
    final UserInput newUserInput2 =
        UserInput.builder().withDomainUsername("namey_" + Instant.now().toEpochMilli()).build();
    final PersonInput newPersonInput2 = PersonInput.builder().withFamilyName("McNameface II")
        .withGivenName("Namey").withStatus(Status.ACTIVE).withUser(true)
        .withUsers(List.of(newUserInput2)).withTenant(getTenantInput(admin.getTenant())).build();
    final Person newUserForTestInactivation2 =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, newPersonInput2));
    nrUpdated = withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(newUserForTestInactivation2), null, false, newNonPrimaryPosition.getUuid()));
    assertThat(nrUpdated).isEqualTo(1);
    newUserForTestInactivation2.setStatus(Status.INACTIVE);
    nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.updatePerson("", false, getPersonInput(newUserForTestInactivation2)));
    assertThat(nrUpdated).isEqualTo(1);
    final Person updateNewUserForTestInactivation2 = withCredentials(adminUser,
        t -> queryExecutor.person(FIELDS, newUserForTestInactivation2.getUuid()));
    assertThat(updateNewUserForTestInactivation2.getAdditionalPositions()).isNull();
    final Position updatedNewNonPrimaryPosition2 = withCredentials(adminUser,
        t -> queryExecutor.position(POSITION_FIELDS, newNonPrimaryPosition.getUuid()));
    assertThat(updatedNewNonPrimaryPosition2.getPerson()).isNull();
  }

  @Test
  void testReactivatePerson() {
    final String noPosUuid = "bdd91de7-09c7-4f09-97e4-d3325bb92dab";
    final String noPosDomainUsername = "nopos";
    final Person noPosPerson =
        withCredentials(jackUser, t -> queryExecutor.person(FIELDS, noPosUuid));
    assertThat(noPosPerson).isNotNull();
    assertThat(noPosPerson.getUuid()).isEqualTo(noPosUuid);
    assertThat(noPosPerson.getUser()).isTrue();
    assertThat(getDomainUsername(noPosPerson)).isEqualTo(noPosDomainUsername);

    // Inactivate user nopos
    noPosPerson.setStatus(Status.INACTIVE);
    Integer nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.updatePerson("", false, getPersonInput(noPosPerson)));
    assertThat(nrUpdated).isEqualTo(1);

    final Person noPosInactive =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, noPosUuid));
    assertThat(noPosInactive.getStatus()).isEqualTo(Status.INACTIVE);
    assertThat(getDomainUsername(noPosInactive)).isEqualTo(getDomainUsername(noPosPerson));
    assertThat(noPosInactive.getUser()).isEqualTo(noPosPerson.getUser());

    // Reactivate user nopos by querying as nopos
    final Person noPosAuth = withCredentials(noPosDomainUsername, t -> queryExecutor.me(FIELDS));
    assertThat(noPosAuth.getStatus()).isEqualTo(Status.ACTIVE);
    assertThat(noPosAuth.getUser()).isTrue();
    assertThat(getDomainUsername(noPosAuth)).isEqualTo(getDomainUsername(noPosPerson));
    assertThat(noPosAuth.getPendingVerification()).isTrue();

    // Until verified, user nopos should not be able to query other stuff
    final Person p1 =
        withCredentials(noPosDomainUsername, t -> queryExecutor.person(FIELDS, noPosUuid));
    assertThat(p1).isNull();

    // Verify user nopos
    final PersonInput noPosReactivateInput = getPersonInput(noPosAuth);
    noPosReactivateInput.setUser(false);
    noPosReactivateInput.getUsers().get(0).setDomainUsername("erin");
    noPosReactivateInput.setPendingVerification(false);
    // Automatic admission requires an explicit request for an active tenant, including
    // when a previously deactivated user enrolls again.
    noPosReactivateInput.setTenantAccessRequest(getTenantInput(noPosPerson.getTenant()));
    nrUpdated = withCredentials(noPosDomainUsername,
        t -> mutationExecutor.updateMe("", false, noPosReactivateInput));
    assertThat(nrUpdated).isEqualTo(1);

    // User nopos should now be fully available again
    final Person noPosReactivated =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, noPosUuid));
    assertThat(noPosReactivated.getStatus()).isEqualTo(Status.ACTIVE);
    assertThat(noPosReactivated.getUser()).isTrue();
    assertThat(getDomainUsername(noPosReactivated)).isEqualTo(getDomainUsername(noPosPerson));
    assertThat(noPosReactivated.getPendingVerification()).isFalse();

    // User nopos should now be able to query other stuff again
    final Person p2 =
        withCredentials(noPosDomainUsername, t -> queryExecutor.person(FIELDS, noPosUuid));
    assertThat(p2).isNotNull();
    assertThat(p2.getUuid()).isEqualTo(noPosUuid);

    // User nopos should not be able to change their own user/domainUsername
    final PersonInput noPosUpdatedInput = getPersonInput(noPosReactivated);
    noPosUpdatedInput.setUser(!noPosReactivated.getUser());
    noPosUpdatedInput.getUsers().get(0).setDomainUsername("erin");
    nrUpdated = withCredentials(noPosDomainUsername,
        t -> mutationExecutor.updateMe("", false, noPosUpdatedInput));
    assertThat(nrUpdated).isEqualTo(1);
    final Person noPosUpdated =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, noPosUuid));
    assertThat(noPosUpdated.getUser()).isEqualTo(noPosPerson.getUser());
    assertThat(getDomainUsername(noPosUpdated)).isEqualTo(getDomainUsername(noPosPerson));
  }

  @Test
  void personCreateSuperuserPermissionTest() {
    createPerson(getSuperuser());
  }

  @Test
  void personCreateRegularUserPermissionTest() {
    createPerson(getRegularUser());
  }

  private void createPerson(Person user) {
    final Position position = user.getPosition();
    final boolean isSuperuser = position.getType() == PositionType.SUPERUSER;
    final Organization organization = position.getOrganization();

    // interlocutor
    final UserInput interlocutorUserInput =
        UserInput.builder().withDomainUsername("namey_" + Instant.now().toEpochMilli()).build();
    final PersonInput interlocutorInput = PersonInput.builder().withFamilyName("Namey McNameface")
        .withStatus(Status.ACTIVE).withUser(true).withUsers(List.of(interlocutorUserInput))
        .withTenant(getTenantInput(admin.getTenant())).build();

    try {
      final Person p = withCredentials(getDomainUsername(user),
          t -> mutationExecutor.createPerson(FIELDS, interlocutorInput));
      if (isSuperuser) {
        assertThat(p).isNotNull();
        assertThat(p.getUuid()).isNotNull();
        // only admins can set user/domainUsername
        assertThat(p.getUser()).isFalse();
        assertThat(getDomainUsername(p)).isNull();
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isSuperuser) {
        fail("Unexpected Exception", expectedException);
      }
    }

    // advisor with no position
    final UserInput advisorNoPositionUserInput =
        UserInput.builder().withDomainUsername("namey_" + Instant.now().toEpochMilli()).build();
    final PersonInput advisorNoPositionInput =
        PersonInput.builder().withFamilyName("Namey McNameface").withStatus(Status.ACTIVE)
            .withUser(true).withUsers(List.of(advisorNoPositionUserInput))
            .withTenant(getTenantInput(admin.getTenant())).build();

    try {
      final Person anp = withCredentials(getDomainUsername(user),
          t -> mutationExecutor.createPerson(FIELDS, advisorNoPositionInput));
      if (isSuperuser) {
        assertThat(anp).isNotNull();
        assertThat(anp.getUuid()).isNotNull();
        // only admins can set user/domainUsername
        assertThat(anp.getUser()).isFalse();
        assertThat(getDomainUsername(anp)).isNull();
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isSuperuser) {
        fail("Unexpected Exception", expectedException);
      }
    }

    // advisor with position in own organization
    final UserInput advisorPositionUserInput =
        UserInput.builder().withDomainUsername("namey_" + Instant.now().toEpochMilli()).build();
    final PersonInput advisorPositionInput =
        PersonInput.builder().withFamilyName("Namey McNameface").withStatus(Status.ACTIVE)
            .withUser(true).withUsers(List.of(advisorPositionUserInput))
            .withTenant(getTenantInput(admin.getTenant())).build();

    final Person ap = assertCreatePerson(user, advisorPositionInput, isSuperuser);
    final PositionSearchQueryInput query = PositionSearchQueryInput.builder()
        .withOrganizationUuid(List.of(organization.getUuid())).withIsFilled(false).build();
    final AnetBeanList_Position searchObjects = withCredentials(getDomainUsername(user),
        t -> queryExecutor.positionList(getListFields(POSITION_FIELDS), query));
    assertThat(searchObjects).isNotNull();
    assertThat(searchObjects.getList()).isNotEmpty();
    final Position freePos = searchObjects.getList().get(0);

    // Put the person in this position
    try {
      final Integer nrAssigned = withCredentials(getDomainUsername(user), t -> mutationExecutor
          .putPersonInPosition("", getPersonInput(ap), null, true, freePos.getUuid()));
      if (isSuperuser) {
        assertThat(nrAssigned).isOne();
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isSuperuser) {
        fail("Unexpected Exception", expectedException);
      }
    }

    // advisor with position in other organization
    final UserInput advisorPosition2UserInput =
        UserInput.builder().withDomainUsername("namey_" + Instant.now().toEpochMilli()).build();
    final PersonInput advisorPosition2Input =
        PersonInput.builder().withFamilyName("Namey McNameface").withStatus(Status.ACTIVE)
            .withUser(true).withUsers(List.of(advisorPosition2UserInput))
            .withTenant(getTenantInput(admin.getTenant())).build();

    final Person ap2 = assertCreatePerson(user, advisorPosition2Input, isSuperuser);
    final List<PositionType> positionTypes = new ArrayList<>();
    positionTypes.add(PositionType.REGULAR);
    final PositionSearchQueryInput query2 =
        PositionSearchQueryInput.builder().withType(positionTypes).withIsFilled(false).build();
    final AnetBeanList_Position searchObjects2 = withCredentials(getDomainUsername(user),
        t -> queryExecutor.positionList(getListFields(POSITION_FIELDS), query2));
    assertThat(searchObjects2).isNotNull();
    assertThat(searchObjects2.getList()).isNotEmpty();
    final Optional<Position> foundPos2 = searchObjects2.getList().stream()
        .filter(p -> !organization.getUuid().equals(p.getOrganization().getUuid())).findFirst();
    assertThat(foundPos2).isPresent();
    final Position freePos2 = foundPos2.get();

    // Put the person in this position
    try {
      withCredentials(getDomainUsername(user), t -> mutationExecutor.putPersonInPosition("",
          getPersonInput(ap2), null, true, freePos2.getUuid()));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }
  }

  private Person assertCreatePerson(Person user, PersonInput advisorPositionInput,
      boolean isSuperuser) {
    Person ap = null;
    try {
      ap = withCredentials(getDomainUsername(user),
          t -> mutationExecutor.createPerson(FIELDS, advisorPositionInput));
      if (isSuperuser) {
        assertThat(ap).isNotNull();
        assertThat(ap.getUuid()).isNotNull();
        // only admins can set user/domainUsername
        assertThat(ap.getUser()).isFalse();
        assertThat(getDomainUsername(ap)).isNull();
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isSuperuser) {
        fail("Unexpected Exception", expectedException);
      }
    }
    return ap;
  }

  @Test
  void testReadCustomSensitiveInformation() {
    // Steve already has sensitive data
    final String steveUuid = getSteveSteveson().getUuid();
    // TP-33: Elizabeth reads Steve's politicalPosition through her EF 1.1 community; being his
    // counterpart no longer gives her his birthday
    checkSensitiveInformation(steveUuid, "elizabeth", List.of(POLITICAL_POSITION_FIELD));
    // Jim has no access to Steve's sensitive data
    checkSensitiveInformation(steveUuid, "jim", List.of());
  }

  @Test
  void testInsertCustomSensitiveInformation() {
    // Christopf has no sensitive data yet
    final String christopfUuid = getChristopfTopferness().getUuid();
    // TP-33: being an administrator does not give access
    checkUnauthorizedSensitiveInformation(christopfUuid, adminUser,
        List.of(BIRTHDAY_FIELD, POLITICAL_POSITION_FIELD));
    // Henry has access to Christopf's birthday
    checkSensitiveInformationEdit(christopfUuid, "henry", List.of(BIRTHDAY_FIELD), true);
    // Bob has access to Christopf's politicalPosition
    checkSensitiveInformationEdit(christopfUuid, "bob", List.of(POLITICAL_POSITION_FIELD), true);
  }

  @Test
  void testCreatePersonWithCustomSensitiveInformation() {
    // Rebecca, a superuser, has a need to know birthdays: she can give one to a person she creates
    final CustomSensitiveInformationInput csiInput =
        CustomSensitiveInformationInput.builder().withCustomFieldName(BIRTHDAY_FIELD)
            .withCustomFieldValue(getCustomFieldValue(BIRTHDAY_FIELD, UUID.randomUUID().toString()))
            .build();
    final PersonInput personInput =
        PersonInput.builder().withFamilyName("Test person with sensitive information")
            .withStatus(Status.ACTIVE).withCustomSensitiveInformation(List.of(csiInput)).build();
    final Person created =
        withCredentials("rebecca", t -> mutationExecutor.createPerson(FIELDS, personInput));
    assertThat(created).isNotNull();
    try {
      final Person person =
          withCredentials("rebecca", t -> queryExecutor.person(FIELDS, created.getUuid()));
      assertThat(person.getCustomSensitiveInformation()).hasSize(1);
      assertJsonEquals(csiInput.getCustomFieldValue(),
          person.getCustomSensitiveInformation().get(0).getCustomFieldValue());
    } finally {
      customSensitiveInformationDao.deleteFor(created.getUuid());
    }
  }

  @Test
  void testUpdatePersonHistory() {
    final OrganizationSearchQueryInput query =
        OrganizationSearchQueryInput.builder().withText("EF 6").build();
    final AnetBeanList_Organization orgs = withCredentials(jackUser,
        t -> queryExecutor.organizationList(getListFields("{ uuid shortName }"), query));
    assertThat(orgs.getList()).isNotEmpty();
    final Organization org = orgs.getList().stream()
        .filter(o -> o.getShortName().equalsIgnoreCase("EF 6")).findFirst().get();
    assertThat(org.getUuid()).isNotNull();

    final PersonInput persInput =
        PersonInput.builder().withFamilyName("Test person for edit history").build();
    final Person person =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, persInput));
    assertThat(person).isNotNull();
    assertThat(person.getUuid()).isNotNull();

    // Create two positions
    final PositionInput testInput1 = PositionInput.builder().withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withName("Test Position for person history edit  1")
        .withOrganization(getOrganizationInput(org))
        .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position createdPos1 = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, testInput1));
    assertThat(createdPos1).isNotNull();
    assertThat(createdPos1.getUuid()).isNotNull();
    assertThat(createdPos1.getName()).isEqualTo(testInput1.getName());

    final PositionInput testInput2 = PositionInput.builder().withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withName("Test Position for person history edit 2")
        .withOrganization(getOrganizationInput(org))
        .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position createdPos2 = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, testInput2));
    assertThat(createdPos2).isNotNull();
    assertThat(createdPos2.getUuid()).isNotNull();
    assertThat(createdPos2.getName()).isEqualTo(testInput2.getName());

    // Update person's position history
    final PersonPositionHistoryInput hist1 = PersonPositionHistoryInput.builder()
        .withCreatedAt(Instant.now().minus(100, ChronoUnit.DAYS))
        .withStartTime(Instant.now().minus(100, ChronoUnit.DAYS))
        .withEndTime(Instant.now().minus(50, ChronoUnit.DAYS))
        .withPosition(getPositionInput(createdPos1)).withPrimary(true).build();
    final PersonPositionHistoryInput hist2 =
        PersonPositionHistoryInput.builder().withCreatedAt(Instant.now().minus(49, ChronoUnit.DAYS))
            .withStartTime(Instant.now().minus(49, ChronoUnit.DAYS)).withEndTime(Instant.now())
            .withPrimary(true).withPosition(getPositionInput(createdPos2)).build();
    final PersonInput personInput = getPersonInput(person);
    personInput.setPreviousPositions(List.of(hist1, hist2));
    withCredentials(adminUser, t -> mutationExecutor.updatePersonHistory("", personInput));
    final Person personUpdated = withCredentials(adminUser,
        t -> queryExecutor.person(PERSON_FIELDS_ONLY_HISTORY, personInput.getUuid()));
    assertThat(personUpdated).isNotNull();
    final List<PersonPositionHistory> previousPositions = personUpdated.getPreviousPositions();
    assertThat(previousPositions).isNotNull();
    assertThat(previousPositions).hasSize(2);
  }

  @Test
  void testUpdateCustomSensitiveInformation() {
    // Steve already has sensitive data
    final String steveUuid = getSteveSteveson().getUuid();
    // TP-33: being an administrator does not give access
    checkUnauthorizedSensitiveInformation(steveUuid, adminUser,
        List.of(BIRTHDAY_FIELD, POLITICAL_POSITION_FIELD));
    // Henry has access to Steve's birthday
    checkSensitiveInformationEdit(steveUuid, "henry", List.of(BIRTHDAY_FIELD), false);
    // Bob has access to Steve's politicalPosition
    checkSensitiveInformationEdit(steveUuid, "bob", List.of(POLITICAL_POSITION_FIELD), false);
  }

  @Test
  void testUpdatePersonPreferences() {
    // Get all preferences
    final List<mil.dds.anet.test.client.Preference> preferences =
        withCredentials(jackUser, t -> queryExecutor.preferences(PREFERENCES_FIELDS));

    // Create Jack preferences
    List<PersonPreferenceInput> personPreferences = new ArrayList<>();
    preferences.forEach(preference -> {
      personPreferences
          .add(getPersonPreferenceInput(getJackJackson().getUuid(), preference.getUuid(), "TRUE"));
    });
    final Integer updatedPreferences = withCredentials(jackUser,
        t -> mutationExecutor.updatePersonPreferences("", personPreferences));
    assertThat(updatedPreferences).isEqualTo(13);
  }

  private Person checkSensitiveInformation(final String personUuid, final String user,
      // List should be in alphabetical order
      final List<String> customSensitiveFields) {
    final int size = customSensitiveFields.size();

    final Person person = withCredentials(user, t -> queryExecutor.person(FIELDS, personUuid));
    assertThat(person).isNotNull();
    assertThat(person.getCustomSensitiveInformation()).hasSize(size);
    assertThat(person.getCustomSensitiveInformation())
        .allMatch(csi -> customSensitiveFields.contains(csi.getCustomFieldName()));

    return person;
  }

  private void checkSensitiveInformationEdit(final String personUuid, final String user,
      // List should be in alphabetical order
      final List<String> customSensitiveFields, final boolean doInsert) {
    final Person person =
        checkSensitiveInformation(personUuid, user, doInsert ? List.of() : customSensitiveFields);

    final int size = customSensitiveFields.size();

    final PersonInput personInput = getInput(person, PersonInput.class);
    if (doInsert) {
      final List<CustomSensitiveInformationInput> csiInput = customSensitiveFields.stream()
          .map(csf -> CustomSensitiveInformationInput.builder().withCustomFieldName(csf)
              .withCustomFieldValue(getCustomFieldValue(csf, UUID.randomUUID().toString())).build())
          .toList();
      personInput.setCustomSensitiveInformation(csiInput);
    } else {
      personInput.getCustomSensitiveInformation().forEach(csiInput -> csiInput.setCustomFieldValue(
          getCustomFieldValue(csiInput.getCustomFieldName(), UUID.randomUUID().toString())));
    }
    final Integer nrUpdated =
        withCredentials(user, t -> mutationExecutor.updatePerson("", false, personInput));
    assertThat(nrUpdated).isEqualTo(1);
    final Person personUpdated =
        withCredentials(user, t -> queryExecutor.person(FIELDS, personInput.getUuid()));
    assertThat(personUpdated).isNotNull();
    assertThat(personUpdated.getCustomSensitiveInformation()).hasSize(size);
    for (int i = 0; i < size; i++) {
      final CustomSensitiveInformationInput csiInput =
          personInput.getCustomSensitiveInformation().get(i);
      final CustomSensitiveInformation csiUpdated =
          personUpdated.getCustomSensitiveInformation().get(i);
      if (doInsert) {
        assertThat(csiUpdated.getUpdatedAt()).isNotNull();
      } else {
        assertThat(csiUpdated.getUpdatedAt()).isAfter(csiInput.getUpdatedAt());
      }
      assertJsonEquals(csiInput.getCustomFieldValue(), csiUpdated.getCustomFieldValue());
    }

    if (doInsert) {
      // Delete customSensitiveInformation again
      final int nrDeleted = customSensitiveInformationDao.deleteFor(personUuid);
      assertThat(nrDeleted).isEqualTo(size);
    } else {
      // Restore previous values
      final PersonInput personInputRestore = getInput(person, PersonInput.class);
      personInputRestore.setUpdatedAt(personUpdated.getUpdatedAt());
      personInput.getCustomSensitiveInformation().forEach(csiInput -> csiInput.setCustomFieldValue(
          getCustomFieldValue(csiInput.getCustomFieldName(), UUID.randomUUID().toString())));
      final Integer nrUpdatedRestore =
          withCredentials(user, t -> mutationExecutor.updatePerson("", false, personInputRestore));
      assertThat(nrUpdatedRestore).isEqualTo(1);
    }
  }

  private String getCustomFieldValue(String fieldName, String value) {
    return String.format("{\"%1$s\":\"%2$s\"}", fieldName, value);
  }

  @Test
  void testUnauthorizedCustomSensitiveInformation() {
    // Try to do some updates that are not allowed
    final String steveUuid = getSteveSteveson().getUuid();
    // Henry only has access to Steve's birthday
    checkUnauthorizedSensitiveInformation(steveUuid, "henry", List.of(POLITICAL_POSITION_FIELD));
    // Bob only has access to Steve's politicalPosition
    checkUnauthorizedSensitiveInformation(steveUuid, "bob", List.of(BIRTHDAY_FIELD));
  }

  private void checkUnauthorizedSensitiveInformation(final String personUuid, final String user,
      // List should be in alphabetical order
      final List<String> customSensitiveFields) {

    final Person person = withCredentials(user, t -> queryExecutor.person(FIELDS, personUuid));
    assertThat(person).isNotNull();
    assertThat(person.getCustomSensitiveInformation())
        .noneMatch(csi -> customSensitiveFields.contains(csi.getCustomFieldName()));

    final String customFieldValue = "__UPDATE_NOT_ALLOWED__";
    final PersonInput personInput = getInput(person, PersonInput.class);
    final List<CustomSensitiveInformationInput> csiInput = customSensitiveFields.stream()
        .map(csf -> CustomSensitiveInformationInput.builder().withCustomFieldName(csf)
            .withCustomFieldValue(getCustomFieldValue(csf, customFieldValue)).build())
        .toList();
    personInput.setCustomSensitiveInformation(csiInput);
    final Instant beforeUpdate = Instant.now();
    final Integer nrUpdated =
        withCredentials(user, t -> mutationExecutor.updatePerson("", false, personInput));
    assertThat(nrUpdated).isEqualTo(1);
    final Person personUpdated =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, personInput.getUuid()));
    assertThat(personUpdated).isNotNull();
    assertThat(personUpdated.getCustomSensitiveInformation())
        .allMatch(csi -> !customFieldValue.equals(csi.getCustomFieldValue())
            && beforeUpdate.isAfter(csi.getUpdatedAt()));
  }

  @Test
  void testIllegalCustomSensitiveInformation() {
    // Try to do some updates that are illegal
    final String steveUuid = getSteveSteveson().getUuid();
    // Bob can access Steve's politicalPosition (TP-33: administrators no longer can)
    final Person person =
        withCredentials(SENSITIVE_USER, t -> queryExecutor.person(FIELDS, steveUuid));
    assertThat(person).isNotNull();
    assertThat(person.getCustomSensitiveInformation()).isNotEmpty();

    // Test with non-existing UUID
    final PersonInput personInput1 = getInput(person, PersonInput.class);
    personInput1.getCustomSensitiveInformation()
        .forEach(csiInput -> csiInput.setUuid(UUID.randomUUID().toString()));
    final Person updatedPerson1 =
        checkIllegalSensitiveInformation(person, personInput1, personInput1);

    // Test with wrong customFieldName
    final PersonInput personInput2 = getInput(updatedPerson1, PersonInput.class);
    personInput2.getCustomSensitiveInformation()
        .forEach(csiInput -> csiInput.setCustomFieldName(
            BIRTHDAY_FIELD.equals(csiInput.getCustomFieldName()) ? POLITICAL_POSITION_FIELD
                : BIRTHDAY_FIELD));
    final Person updatedPerson2 =
        checkIllegalSensitiveInformation(updatedPerson1, personInput2, personInput2);

    // Test with wrong relatedObjectUuid
    final PersonInput personInput3 = getInput(updatedPerson2, PersonInput.class);
    final PersonInput otherPersonInput = getInput(getNickNicholson(), PersonInput.class);
    otherPersonInput.setCustomSensitiveInformation(personInput3.getCustomSensitiveInformation());
    final Person updatedPerson3 =
        checkIllegalSensitiveInformation(updatedPerson2, otherPersonInput, personInput3);
    final Person otherPersonUpdated = withCredentials(SENSITIVE_USER,
        t -> queryExecutor.person(FIELDS, otherPersonInput.getUuid()));
    assertThat(otherPersonUpdated).isNotNull();
    assertThat(otherPersonUpdated.getCustomSensitiveInformation()).isEmpty();

    // Test with wrong relatedObjectType
    final PersonInput personInput4 = getInput(updatedPerson3, PersonInput.class);
    final PositionInput positionInput = personInput4.getPosition();
    positionInput.setCustomSensitiveInformation(personInput4.getCustomSensitiveInformation());
    final Integer nrUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updatePosition("", false, positionInput));
    assertThat(nrUpdated).isEqualTo(1);
    final Position positionUpdated = withCredentials(adminUser,
        t -> queryExecutor.position(POSITION_FIELDS, positionInput.getUuid()));
    assertThat(positionUpdated).isNotNull();
    assertThat(positionUpdated.getCustomSensitiveInformation()).isEmpty();
    final Person personUpdated =
        withCredentials(SENSITIVE_USER, t -> queryExecutor.person(FIELDS, personInput4.getUuid()));
    assertThat(personUpdated).isNotNull();
    assertCsi(personUpdated.getCustomSensitiveInformation(),
        person.getCustomSensitiveInformation());
  }

  private Person checkIllegalSensitiveInformation(final Person person,
      final PersonInput personToUpdate, final PersonInput personToCheck) {
    // The administrator may edit both people; the illegal changes are refused regardless
    final Integer nrUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updatePerson("", false, personToUpdate));
    assertThat(nrUpdated).isEqualTo(1);
    final Person personUpdated =
        withCredentials(SENSITIVE_USER, t -> queryExecutor.person(FIELDS, personToCheck.getUuid()));
    assertThat(personUpdated).isNotNull();
    assertCsi(personUpdated.getCustomSensitiveInformation(),
        person.getCustomSensitiveInformation());
    return personUpdated;
  }

  private void assertCsi(final List<CustomSensitiveInformation> csiList1,
      List<CustomSensitiveInformation> csiList2) {
    assertThat(csiList1).hasSameSizeAs(csiList2);
    for (int i = 0; i < csiList1.size(); i++) {
      final CustomSensitiveInformation csi1 = csiList1.get(i);
      final CustomSensitiveInformation csi2 = csiList2.get(i);
      assertThat(csi1.getUuid()).isEqualTo(csi2.getUuid());
      assertThat(csi1.getCustomFieldName()).isEqualTo(csi2.getCustomFieldName());
      assertJsonEquals(csi2.getCustomFieldValue(), csi1.getCustomFieldValue());
      assertThat(csi1.getRelatedObjectType()).isEqualTo(csi2.getRelatedObjectType());
      assertThat(csi1.getRelatedObjectUuid()).isEqualTo(csi2.getRelatedObjectUuid());
      assertThat(csi1.getCreatedAt()).isEqualTo(csi2.getCreatedAt());
      assertThat(csi1.getUpdatedAt()).isEqualTo(csi2.getUpdatedAt());
    }
  }

  @Test
  void shouldBeSearchableViaCustomFields() {
    final var searchText = "ipsum";
    final PersonSearchQueryInput query =
        PersonSearchQueryInput.builder().withText(searchText).build();
    final AnetBeanList_Person searchObjects =
        withCredentials(adminUser, t -> queryExecutor.personList(getListFields(FIELDS), query));
    assertThat(searchObjects).isNotNull();
    assertThat(searchObjects.getTotalCount()).isOne();
    assertThat(searchObjects.getList()).allSatisfy(
        searchResult -> assertThat(searchResult.getCustomFields()).contains(searchText));
  }

  @Test
  void testUpdateConflict() {
    final String testUuid = "d9f3ee10-6e01-4d57-9916-67978608e9ba";
    final Person test = withCredentials(adminUser, t -> queryExecutor.person(FIELDS, testUuid));

    // Update it
    final PersonInput updatedInput = getPersonInput(test);
    final String updatedBiography = UUID.randomUUID().toString();
    updatedInput.setBiography(updatedBiography);
    final Integer nrUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updatePerson("", false, updatedInput));
    assertThat(nrUpdated).isOne();
    final Person updated = withCredentials(adminUser, t -> queryExecutor.person(FIELDS, testUuid));
    assertThat(updated.getUpdatedAt()).isAfter(test.getUpdatedAt());
    assertThat(updated.getBiography()).isEqualTo(updatedBiography);

    // Try to update it again, with the input that is now outdated
    final PersonInput outdatedInput = getPersonInput(test);
    try {
      withCredentials(adminUser, t -> mutationExecutor.updatePerson("", false, outdatedInput));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      final Throwable rootCause = ExceptionUtils.getRootCause(expectedException);
      if (!(rootCause instanceof WebClientResponseException.Conflict)) {
        fail("Expected WebClientResponseException.Conflict");
      }
    }

    // Now do a force-update
    final Integer nrForceUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updatePerson("", true, outdatedInput));
    assertThat(nrForceUpdated).isOne();
    final Person forceUpdated =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, testUuid));
    assertThat(forceUpdated.getUpdatedAt()).isAfter(updated.getUpdatedAt());
    assertThat(forceUpdated.getBiography()).isEqualTo(test.getBiography());
  }

  @Test
  void testUpdateMeConflict() {
    final String testUuid = "df9c7381-56ac-4bc5-8e24-ec524bccd7e9";
    final String regularUser = "erin";
    final Person test = withCredentials(regularUser, t -> queryExecutor.me(FIELDS));

    // Update it
    final PersonInput updatedInput = getPersonInput(test);
    final String updatedBiography = UUID.randomUUID().toString();
    updatedInput.setBiography(updatedBiography);
    final Integer nrUpdated =
        withCredentials(regularUser, t -> mutationExecutor.updateMe("", false, updatedInput));
    assertThat(nrUpdated).isOne();
    final Person updated =
        withCredentials(regularUser, t -> queryExecutor.person(FIELDS, testUuid));
    assertThat(updated.getUpdatedAt()).isAfter(test.getUpdatedAt());
    assertThat(updated.getBiography()).isEqualTo(updatedBiography);

    // Try to update it again, with the input that is now outdated
    final PersonInput outdatedInput = getPersonInput(test);
    try {
      withCredentials(regularUser, t -> mutationExecutor.updateMe("", false, outdatedInput));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      final Throwable rootCause = ExceptionUtils.getRootCause(expectedException);
      if (!(rootCause instanceof WebClientResponseException.Conflict)) {
        fail("Expected WebClientResponseException.Conflict");
      }
    }

    // Now do a force-update
    final Integer nrForceUpdated =
        withCredentials(regularUser, t -> mutationExecutor.updateMe("", true, outdatedInput));
    assertThat(nrForceUpdated).isOne();
    final Person forceUpdated =
        withCredentials(regularUser, t -> queryExecutor.person(FIELDS, testUuid));
    assertThat(forceUpdated.getUpdatedAt()).isAfter(updated.getUpdatedAt());
    assertThat(forceUpdated.getBiography()).isEqualTo(test.getBiography());
  }
}
