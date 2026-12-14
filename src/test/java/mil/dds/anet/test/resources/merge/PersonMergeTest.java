package mil.dds.anet.test.resources.merge;

import static mil.dds.anet.test.resources.PersonResourceTest.FIELDS;
import static mil.dds.anet.test.resources.PersonResourceTest.POSITION_FIELDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.resources.AttachmentResource;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.AnetBeanList_Location;
import mil.dds.anet.test.client.AttachmentInput;
import mil.dds.anet.test.client.GenericRelatedObjectInput;
import mil.dds.anet.test.client.Location;
import mil.dds.anet.test.client.LocationSearchQueryInput;
import mil.dds.anet.test.client.LocationType;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.PersonPositionHistoryInput;
import mil.dds.anet.test.client.PersonTenantProfileInput;
import mil.dds.anet.test.client.PhoneNumber;
import mil.dds.anet.test.client.PhoneNumberInput;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionInput;
import mil.dds.anet.test.client.PositionRole;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.client.User;
import mil.dds.anet.test.client.UserInput;
import mil.dds.anet.test.utils.UtilsTest;
import mil.dds.anet.utils.DaoUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PersonMergeTest extends AnetApplicationTest {

  @ParameterizedTest
  @MethodSource("provideMergeTestParameters")
  void testMerge(boolean subscribeToLoser, boolean subscribeToWinner) {
    final String objectType = PersonDao.TABLE_NAME;

    final LocationSearchQueryInput lsq =
        LocationSearchQueryInput.builder().withType(LocationType.COUNTRY).withPageSize(2).build();
    final AnetBeanList_Location locationList = withCredentials(adminUser,
        t -> queryExecutor.locationList(getListFields("{ uuid name }"), lsq));
    assertThat(locationList).isNotNull();
    assertThat(locationList.getList()).hasSize(2);
    final Location loserCountry = locationList.getList().get(0);
    final Location winnerCountry = locationList.getList().get(0);

    // Create a person
    final UserInput loserUser =
        UserInput.builder().withDomainUsername("loserUser." + UUID.randomUUID()).build();
    final PersonInput loserInput1 = PersonInput.builder().withFamilyName("Loser for Merging")
        .withCountry(getLocationInput(loserCountry)).withUsers(List.of(loserUser)).build();
    final Person loser1 =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, loserInput1));
    assertThat(loser1).isNotNull();
    assertThat(loser1.getUuid()).isNotNull();

    // Create a Position
    final PositionInput testInput = PositionInput.builder()
        .withName("A Test Position created by mergePeopleTest").withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE).build();

    // Assign to an AO
    final Organization ao = withCredentials(adminUser, t -> mutationExecutor
        .createOrganization("{ uuid }", TestData.createAdvisorOrganizationInput(true)));
    testInput.setOrganization(getOrganizationInput(ao));
    testInput.setLocation(getLocationInput(getGeneralHospital()));

    final Position created = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, testInput));
    assertThat(created).isNotNull();
    assertThat(created.getUuid()).isNotNull();
    assertThat(created.getName()).isEqualTo(testInput.getName());

    // Assign the loser into the position
    Integer nrUpdated = withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(loser1), null, true, created.getUuid()));
    assertThat(nrUpdated).isEqualTo(1);

    // Create two positions
    final PositionInput testInput1 = PositionInput.builder().withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withName("Test Position for person history edit  1")
        .withOrganization(getOrganizationInput(ao))
        .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position createdPos1 = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, testInput1));
    assertThat(createdPos1).isNotNull();
    assertThat(createdPos1.getUuid()).isNotNull();
    assertThat(createdPos1.getName()).isEqualTo(testInput1.getName());

    final PositionInput testInput2 = PositionInput.builder().withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withName("Test Position for person history edit 2")
        .withOrganization(getOrganizationInput(ao))
        .withLocation(getLocationInput(getGeneralHospital())).withStatus(Status.ACTIVE).build();
    final Position createdPos2 = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, testInput2));
    assertThat(createdPos2).isNotNull();
    assertThat(createdPos2.getUuid()).isNotNull();
    assertThat(createdPos2.getName()).isEqualTo(testInput2.getName());

    // Add an attachment
    final GenericRelatedObjectInput loserPersonAttachment = GenericRelatedObjectInput.builder()
        .withRelatedObjectType(objectType).withRelatedObjectUuid(loser1.getUuid()).build();
    final AttachmentInput loserPersonAttachmentInput =
        AttachmentInput.builder().withFileName("testLoserPersonAttachment.jpg")
            .withMimeType(AttachmentResource.getAllowedMimeTypes().get(0))
            .withAttachmentRelatedObjects(List.of(loserPersonAttachment)).build();
    final String createdLoserPersonAttachmentUuid = withCredentials(adminUser,
        t -> mutationExecutor.createAttachment("", loserPersonAttachmentInput));
    assertThat(createdLoserPersonAttachmentUuid).isNotNull();

    // Subscribe to the person
    final String loserSubscriptionUuid = addSubscription(subscribeToLoser, objectType,
        loser1.getUuid(), t -> mutationExecutor.updatePerson("", false, getPersonInput(loser1)));

    // Create a person
    final UserInput winnerUser =
        UserInput.builder().withDomainUsername("winnerUser." + UUID.randomUUID()).build();
    final PersonInput winnerInput = PersonInput.builder().withFamilyName("Winner for merging")
        .withStatus(Status.ACTIVE)
        // set HTML of biography
        .withBiography(UtilsTest.getCombinedHtmlTestCase().getInput())
        // set JSON of customFields
        .withCustomFields(UtilsTest.getCombinedJsonTestCase().getInput()).withGender("Female")
        .withCountry(getLocationInput(winnerCountry)).withCode("1234568")
        .withEndOfTourDate(
            ZonedDateTime.of(2020, 4, 1, 0, 0, 0, 0, DaoUtils.getServerNativeZoneId()).toInstant())
        .withUsers(List.of(winnerUser)).build();

    final Person winner =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, winnerInput));
    assertThat(winner).isNotNull();
    assertThat(winner.getUuid()).isNotNull();

    // Put the person in a position
    final Integer nrAssigned = withCredentials(adminUser, t -> mutationExecutor
        .putPersonInPosition("", getPersonInput(winner), null, true, createdPos2.getUuid()));
    assertThat(nrAssigned).isOne();

    // Update the position history
    final PersonPositionHistoryInput hist1 = PersonPositionHistoryInput.builder()
        .withCreatedAt(Instant.now().minus(100, ChronoUnit.DAYS))
        .withStartTime(Instant.now().minus(100, ChronoUnit.DAYS))
        .withEndTime(Instant.now().minus(50, ChronoUnit.DAYS)).withPrimary(true)
        .withPosition(getPositionInput(createdPos1)).build();
    final PersonPositionHistoryInput hist2 =
        PersonPositionHistoryInput.builder().withCreatedAt(Instant.now().minus(49, ChronoUnit.DAYS))
            .withStartTime(Instant.now().minus(49, ChronoUnit.DAYS)).withEndTime(Instant.now())
            .withPrimary(true).withPosition(getPositionInput(createdPos2)).build();
    final PersonInput historyUpdateInput = getPersonInput(winner);
    historyUpdateInput.setPreviousPositions(List.of(hist1, hist2));
    withCredentials(adminUser, t -> mutationExecutor.updatePersonHistory("", historyUpdateInput));

    // Add an attachment
    final GenericRelatedObjectInput winnerPersonAttachment = GenericRelatedObjectInput.builder()
        .withRelatedObjectType(objectType).withRelatedObjectUuid(winner.getUuid()).build();
    final AttachmentInput winnerPersonAttachmentInput =
        AttachmentInput.builder().withFileName("testLoserPersonAttachment.jpg")
            .withMimeType(AttachmentResource.getAllowedMimeTypes().get(0))
            .withAttachmentRelatedObjects(List.of(winnerPersonAttachment)).build();
    final String createdWinnerPersonAttachmentUuid = withCredentials(adminUser,
        t -> mutationExecutor.createAttachment("", winnerPersonAttachmentInput));
    assertThat(createdWinnerPersonAttachmentUuid).isNotNull();

    // Subscribe to the person
    final String winnerSubscriptionUuid = addSubscription(subscribeToWinner, objectType,
        winner.getUuid(), t -> mutationExecutor.updatePerson("", false, getPersonInput(winner)));

    // Try to set the users
    winnerInput.setUsers(List.of(loserUser));

    // Merge the two persons
    winnerInput.setUuid(winner.getUuid());
    nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.mergePeople("", loser1.getUuid(), true, winnerInput));
    assertThat(nrUpdated).isOne();

    // Assert that loser is gone.
    try {
      withCredentials(adminUser, t -> queryExecutor.person(FIELDS, loser1.getUuid()));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }

    // Check that attachments have been merged
    final Person mergedPerson =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, winnerInput.getUuid()));
    assertThat(mergedPerson.getAttachments()).hasSize(2);

    // Check that the winner has all the users from both
    final List<String> mergedDomainUsernames =
        List.of(winnerUser.getDomainUsername(), loserUser.getDomainUsername());
    assertThat(mergedPerson.getUsers().stream().map(User::getDomainUsername).toList())
        .hasSameElementsAs(mergedDomainUsernames);

    // Check the subscriptions and updates
    checkSubscriptionsAndUpdatesAfterMerge(subscribeToLoser || subscribeToWinner, objectType,
        loser1.getUuid(), winner.getUuid());
    // And unsubscribe
    deleteSubscription(subscribeToWinner, loserSubscriptionUuid);
    deleteSubscription(false, winnerSubscriptionUuid);

    // Assert that the loser's position is now empty.
    Position loserPos =
        withCredentials(adminUser, t -> queryExecutor.position(POSITION_FIELDS, created.getUuid()));
    assertThat(loserPos.getPerson()).isNull();

    // Assert that winner has correct country
    assertThat(mergedPerson.getCountry()).isNotNull();
    assertThat(mergedPerson.getCountry().getUuid()).isEqualTo(winnerCountry.getUuid());
    assertThat(mergedPerson.getCountry().getName()).isEqualTo(winnerCountry.getName());

    // Re-create loser and put into the position.
    final PersonInput loserInput2 =
        PersonInput.builder().withFamilyName("Loser for Merging").build();
    final Person loser2 =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, loserInput2));
    assertThat(loser2).isNotNull();
    assertThat(loser2.getUuid()).isNotNull();

    nrUpdated = withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(loser2), null, true, created.getUuid()));
    assertThat(nrUpdated).isEqualTo(1);

    nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.mergePeople("", loser2.getUuid(), false, winnerInput));
    assertThat(nrUpdated).isEqualTo(1);

    // Assert that loser is gone.
    try {
      withCredentials(adminUser, t -> queryExecutor.person(FIELDS, loser2.getUuid()));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }

    // Assert that the winner is in the loser's position.
    loserPos =
        withCredentials(adminUser, t -> queryExecutor.position(POSITION_FIELDS, created.getUuid()));
    assertThat(loserPos.getPerson().getUuid()).isEqualTo(winner.getUuid());
  }

  @Test
  void testMergeNoHistory() {
    // Create a person
    final PersonInput loserInput =
        PersonInput.builder().withFamilyName("Loser for Merging").build();
    final Person loser =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, loserInput));
    assertThat(loser).isNotNull();
    assertThat(loser.getUuid()).isNotNull();

    final PersonInput winnerInput = PersonInput.builder().withFamilyName("Winner for merging")
        .withStatus(Status.ACTIVE)
        // set HTML of biography
        .withBiography(UtilsTest.getCombinedHtmlTestCase().getInput())
        // set JSON of customFields
        .withCustomFields(UtilsTest.getCombinedJsonTestCase().getInput()).withGender("Female")
        .withCode("1234568")
        .withEndOfTourDate(
            ZonedDateTime.of(2020, 4, 1, 0, 0, 0, 0, DaoUtils.getServerNativeZoneId()).toInstant())
        .build();

    final Person winner1 =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, winnerInput));
    assertThat(winner1).isNotNull();
    assertThat(winner1.getUuid()).isNotNull();
    winnerInput.setUuid(winner1.getUuid());
    final Integer nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.mergePeople("", loser.getUuid(), false, winnerInput));
    assertThat(nrUpdated).isEqualTo(1);

    // Assert that loser is gone.
    try {
      withCredentials(adminUser, t -> queryExecutor.person(FIELDS, loser.getUuid()));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }

    // Assert that the winner has no position and no history
    final Person winner2 =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, winner1.getUuid()));
    assertThat(winner2.getPosition()).isNull();
    assertThat(winner2.getPreviousPositions()).isNullOrEmpty();
  }

  @Test
  void testMergePhoneNumbers() {
    final PersonInput loserInput =
        PersonInput.builder().withFamilyName("Loser Phone Merge").withStatus(Status.ACTIVE)
            .withPhoneNumber(
                List.of(PhoneNumberInput.builder().withType("Work").withDetails("+1-111").build(),
                    PhoneNumberInput.builder().withType("Fax").withDetails("+1-222").build()))
            .withTenantProfile(getTenantProfile("+1-333")).build();
    final Person loser =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, loserInput));
    assertThat(loser).isNotNull();

    final PersonInput winnerInput =
        PersonInput.builder().withFamilyName("Winner Phone Merge").withStatus(Status.ACTIVE)
            .withPhoneNumber(
                List.of(PhoneNumberInput.builder().withType("Work").withDetails("+9-999").build(),
                    PhoneNumberInput.builder().withType("Mobile").withDetails("+9-888").build()))
            .withTenantProfile(getTenantProfile("+9-777")).build();
    final Person winner =
        withCredentials(adminUser, t -> mutationExecutor.createPerson(FIELDS, winnerInput));
    assertThat(winner).isNotNull();

    // Same as the merge UI: keep winner Work/Mobile, take loser Fax (one number per type)
    winnerInput.setUuid(winner.getUuid());
    winnerInput.setPhoneNumber(
        List.of(PhoneNumberInput.builder().withType("Work").withDetails("+9-999").build(),
            PhoneNumberInput.builder().withType("Mobile").withDetails("+9-888").build(),
            PhoneNumberInput.builder().withType("Fax").withDetails("+1-222").build()));
    winnerInput.setTenantProfile(getTenantProfile("+1-333"));
    final Integer nrUpdated = withCredentials(adminUser,
        t -> mutationExecutor.mergePeople("", loser.getUuid(), true, winnerInput));
    assertThat(nrUpdated).isOne();

    final Person merged =
        withCredentials(adminUser, t -> queryExecutor.person(FIELDS, winner.getUuid()));
    assertThat(merged.getPhoneNumber()).extracting(PhoneNumber::getType, PhoneNumber::getDetails)
        .containsExactly(tuple("Work", "+9-999"), tuple("Mobile", "+9-888"),
            tuple("Fax", "+1-222"));
    assertThat(merged.getTenantProfile().getPhoneNumber()).extracting(PhoneNumber::getDetails)
        .containsExactly("+1-333");
  }

  private static PersonTenantProfileInput getTenantProfile(String phoneNumber) {
    return PersonTenantProfileInput.builder()
        .withPhoneNumber(
            List.of(PhoneNumberInput.builder().withType("Work").withDetails(phoneNumber).build()))
        .build();
  }

  @Test
  void testMergeSame() {
    try {
      withCredentials(adminUser,
          t -> mutationExecutor.mergePeople("", admin.getUuid(), true, getPersonInput(admin)));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }
  }

  @Test
  void testMergeUnknownWinner() {
    try {
      final PersonInput winner = getPersonInput(admin);
      winner.setUuid(UUID.randomUUID().toString());
      withCredentials(adminUser,
          t -> mutationExecutor.mergePeople("", admin.getUuid(), true, winner));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }
  }

  @Test
  void testMergeUnknownLoser() {
    try {
      withCredentials(adminUser, t -> mutationExecutor.mergePeople("", UUID.randomUUID().toString(),
          true, getPersonInput(admin)));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }
  }
}
