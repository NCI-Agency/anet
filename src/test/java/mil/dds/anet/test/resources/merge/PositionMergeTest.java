package mil.dds.anet.test.resources.merge;

import static mil.dds.anet.test.resources.PositionResourceTest.FIELDS;
import static mil.dds.anet.test.resources.PositionResourceTest.ORGANIZATION_FIELDS;
import static mil.dds.anet.test.resources.PositionResourceTest.PERSON_FIELDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.resources.AttachmentResource;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.client.AnetBeanList_Organization;
import mil.dds.anet.test.client.AttachmentInput;
import mil.dds.anet.test.client.GenericRelatedObjectInput;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.OrganizationSearchQueryInput;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionInput;
import mil.dds.anet.test.client.PositionRole;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.Report;
import mil.dds.anet.test.client.ReportInput;
import mil.dds.anet.test.client.ReportPerson;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.resources.PersonResourceTest;
import mil.dds.anet.test.resources.PositionResourceTest;
import mil.dds.anet.test.resources.ReportResourceTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PositionMergeTest extends AnetApplicationTest {

  @ParameterizedTest
  @MethodSource("provideMergeTestParameters")
  void testMerge(boolean subscribeToLoser, boolean subscribeToWinner) {
    final String objectType = PositionDao.TABLE_NAME;

    // Create a new position and designate the person upfront
    final PersonInput testPersonInput = PersonInput.builder()
        .withFamilyName("MergePositionsTest Person").withStatus(Status.ACTIVE).build();

    final Person testPerson = withCredentials(adminUser,
        t -> mutationExecutor.createPerson(PERSON_FIELDS, testPersonInput));
    assertThat(testPerson).isNotNull();
    assertThat(testPerson.getUuid()).isNotNull();

    final OrganizationSearchQueryInput queryOrgs =
        OrganizationSearchQueryInput.builder().withText("Ministry").build();
    final AnetBeanList_Organization orgs = withCredentials(adminUser,
        t -> queryExecutor.organizationList(getListFields(ORGANIZATION_FIELDS), queryOrgs));
    assertThat(orgs.getList()).isNotEmpty();

    final PositionInput firstPositionInput = PositionInput.builder()
        .withName("MergePositionsTest First Position").withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withOrganization(getOrganizationInput(orgs.getList().get(0)))
        .withStatus(Status.ACTIVE).build();

    final Position firstPosition = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(FIELDS, firstPositionInput));
    assertThat(firstPosition).isNotNull();
    assertThat(firstPosition.getUuid()).isNotNull();

    // Put person in this position
    final Integer nrAssigned = withCredentials(adminUser, t -> mutationExecutor
        .putPersonInPosition("", getPersonInput(testPerson), null, true, firstPosition.getUuid()));
    assertThat(nrAssigned).isOne();
    final Position updatedFirstPosition =
        withCredentials(adminUser, t -> queryExecutor.position(FIELDS, firstPosition.getUuid()));

    // Add an attachment
    final GenericRelatedObjectInput loserPositionAttachment = GenericRelatedObjectInput.builder()
        .withRelatedObjectType(objectType).withRelatedObjectUuid(firstPosition.getUuid()).build();
    final AttachmentInput loserPositionAttachmentInput =
        AttachmentInput.builder().withFileName("testLoserPositionAttachment.jpg")
            .withMimeType(AttachmentResource.getAllowedMimeTypes().get(0))
            .withAttachmentRelatedObjects(List.of(loserPositionAttachment)).build();
    final String createdLoserPositionAttachmentUuid = withCredentials(adminUser,
        t -> mutationExecutor.createAttachment("", loserPositionAttachmentInput));
    assertThat(createdLoserPositionAttachmentUuid).isNotNull();

    // Subscribe to the position
    final String winnerSubscriptionUuid = addSubscription(subscribeToWinner, objectType,
        firstPosition.getUuid(),
        t -> mutationExecutor.updatePosition("", false, getPositionInput(updatedFirstPosition)));

    final PositionInput secondPositionInput = PositionInput.builder()
        .withName("MergePositionsTest Second Position").withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withOrganization(getOrganizationInput(orgs.getList().get(0)))
        .withStatus(Status.ACTIVE).build();

    final Position secondPosition = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(FIELDS, secondPositionInput));
    assertThat(secondPosition).isNotNull();
    assertThat(secondPosition.getUuid()).isNotNull();

    // Add an attachment
    final GenericRelatedObjectInput winnerPositionAttachment = GenericRelatedObjectInput.builder()
        .withRelatedObjectType(objectType).withRelatedObjectUuid(secondPosition.getUuid()).build();
    final AttachmentInput winnerPositionAttachmentInput =
        AttachmentInput.builder().withFileName("testLoserPositionAttachment.jpg")
            .withMimeType(AttachmentResource.getAllowedMimeTypes().get(0))
            .withAttachmentRelatedObjects(List.of(winnerPositionAttachment)).build();
    final String createdWinnerPositionAttachmentUuid = withCredentials(adminUser,
        t -> mutationExecutor.createAttachment("", winnerPositionAttachmentInput));
    assertThat(createdWinnerPositionAttachmentUuid).isNotNull();

    // Subscribe to the position
    final String loserSubscriptionUuid =
        addSubscription(subscribeToLoser, objectType, secondPosition.getUuid(),
            t -> mutationExecutor.updatePosition("", false, getPositionInput(secondPosition)));

    final PositionInput mergedPositionInput = getPositionInput(firstPosition);
    mergedPositionInput.setPerson(getPersonInput(testPerson));
    mergedPositionInput.setStatus(secondPosition.getStatus());
    mergedPositionInput.setType(secondPosition.getType());

    // Try to pick the empty position history of the loser position
    assertThatCode(() -> {
      withCredentials(adminUser, t -> mutationExecutor.mergePositions("", secondPosition.getUuid(),
          false, mergedPositionInput));
    }).withFailMessage("Expected an Exception").isInstanceOf(Exception.class);

    // Merge the two positions
    final int nrUpdated = withCredentials(adminUser, t -> mutationExecutor.mergePositions("",
        secondPosition.getUuid(), true, mergedPositionInput));
    assertThat(nrUpdated).isOne();

    // Assert that loser is gone.
    try {
      withCredentials(adminUser, t -> queryExecutor.position(FIELDS, secondPosition.getUuid()));
      fail("Expected an Exception");
    } catch (Exception expectedException) {
      // OK
    }

    // Check that attachments have been merged
    final Position mergedPosition = withCredentials(adminUser,
        t -> queryExecutor.position(PositionResourceTest.FIELDS, mergedPositionInput.getUuid()));
    assertThat(mergedPosition.getAttachments()).hasSize(2);

    // Check the subscriptions and updates
    checkSubscriptionsAndUpdatesAfterMerge(subscribeToLoser || subscribeToWinner, objectType,
        secondPosition.getUuid(), firstPosition.getUuid());
    // And unsubscribe
    deleteSubscription(subscribeToWinner, loserSubscriptionUuid);
    deleteSubscription(false, winnerSubscriptionUuid);
  }

  @Test
  void testMergeCannotMoveToOtherOrganization() {
    final OrganizationSearchQueryInput queryOrgs =
        OrganizationSearchQueryInput.builder().withText("Ministry").build();
    final AnetBeanList_Organization orgs = withCredentials(adminUser,
        t -> queryExecutor.organizationList(getListFields(ORGANIZATION_FIELDS), queryOrgs));
    assertThat(orgs.getList()).hasSizeGreaterThanOrEqualTo(2);
    final Organization org1 = orgs.getList().get(0);
    final Organization org2 = orgs.getList().get(1);
    assertThat(org2.getUuid()).isNotEqualTo(org1.getUuid());

    // Two positions, both in org1
    final Position winner = createPosition("MergeOrgTest Winner", org1);
    final Position loser = createPosition("MergeOrgTest Loser", org1);

    // Try to merge them, but put the merged position in org2
    final PositionInput mergedPositionInput = getPositionInput(winner);
    mergedPositionInput.setOrganization(getOrganizationInput(org2));
    assertThatThrownBy(() -> withCredentials(adminUser,
        t -> mutationExecutor.mergePositions("", loser.getUuid(), true, mergedPositionInput)))
        .hasMessageContaining("400 Bad Request");

    // Nothing should have changed
    final Position winnerAfter =
        withCredentials(adminUser, t -> queryExecutor.position(FIELDS, winner.getUuid()));
    assertThat(winnerAfter.getOrganization().getUuid()).isEqualTo(org1.getUuid());
    final Position loserAfter =
        withCredentials(adminUser, t -> queryExecutor.position(FIELDS, loser.getUuid()));
    assertThat(loserAfter).isNotNull();
  }

  @Test
  void testMergeWithoutLoser() {
    final OrganizationSearchQueryInput queryOrgs =
        OrganizationSearchQueryInput.builder().withText("Ministry").build();
    final AnetBeanList_Organization orgs = withCredentials(adminUser,
        t -> queryExecutor.organizationList(getListFields(ORGANIZATION_FIELDS), queryOrgs));
    assertThat(orgs.getList()).isNotEmpty();
    final Position winner = createPosition("MergeNullLoserTest Winner", orgs.getList().get(0));

    // A missing loserUuid should be rejected as a bad request, not as an internal error
    final PositionInput mergedPositionInput = getPositionInput(winner);
    assertThatThrownBy(() -> withCredentials(adminUser,
        t -> mutationExecutor.mergePositions("", null, true, mergedPositionInput)))
        .hasMessageContaining("400 Bad Request");
  }

  private Position createPosition(final String name, final Organization org) {
    final PositionInput positionInput = PositionInput.builder().withName(name)
        .withType(PositionType.REGULAR).withRole(PositionRole.MEMBER)
        .withOrganization(getOrganizationInput(org)).withStatus(Status.ACTIVE).build();
    final Position position =
        withCredentials(adminUser, t -> mutationExecutor.createPosition(FIELDS, positionInput));
    assertThat(position).isNotNull();
    assertThat(position.getUuid()).isNotNull();
    return position;
  }

  @Test
  void testMergeReportPositions() {
    final OrganizationSearchQueryInput queryOrgs =
        OrganizationSearchQueryInput.builder().withText("Ministry").build();
    final AnetBeanList_Organization orgs = withCredentials(adminUser,
        t -> queryExecutor.organizationList(getListFields(ORGANIZATION_FIELDS), queryOrgs));
    assertThat(orgs.getList()).isNotEmpty();

    // Create a report attendee person and give him a position
    final PersonInput testPersonInput = PersonInput.builder()
        .withFamilyName("ReportAttendee Person").withStatus(Status.ACTIVE).build();
    final Person testPerson = withCredentials(adminUser,
        t -> mutationExecutor.createPerson(PERSON_FIELDS, testPersonInput));
    final PositionInput firstPositionInput = PositionInput.builder()
        .withName("ReportAttendee First Position").withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withOrganization(getOrganizationInput(orgs.getList().get(0)))
        .withStatus(Status.ACTIVE).build();
    final Position firstPosition = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(FIELDS, firstPositionInput));
    withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(testPerson), null, true, firstPosition.getUuid()));
    final Person updatedTestPerson = withCredentials(adminUser,
        t -> queryExecutor.person(PersonResourceTest.FIELDS, testPerson.getUuid()));

    // Create a report attendee person and give him a position
    final PersonInput testPersonInput2 = PersonInput.builder()
        .withFamilyName("ReportAttendee Person 2").withStatus(Status.ACTIVE).build();
    final Person testPerson2 = withCredentials(adminUser,
        t -> mutationExecutor.createPerson(PERSON_FIELDS, testPersonInput2));
    final PositionInput secondPositionInput = PositionInput.builder()
        .withName("ReportAttendee Second Position").withType(PositionType.REGULAR)
        .withRole(PositionRole.MEMBER).withOrganization(getOrganizationInput(orgs.getList().get(0)))
        .withStatus(Status.ACTIVE).build();
    final Position secondPosition = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(FIELDS, secondPositionInput));
    withCredentials(adminUser, t -> mutationExecutor.putPersonInPosition("",
        getPersonInput(testPerson2), null, true, secondPosition.getUuid()));
    final Person updatedTestPerson2 = withCredentials(adminUser,
        t -> queryExecutor.person(PersonResourceTest.FIELDS, testPerson2.getUuid()));

    // Put these two people in a report
    final ReportPerson reportAdvisor1 = personToPrimaryReportAuthor(updatedTestPerson);
    final ReportPerson reportAdvisor2 = personToReportPerson(updatedTestPerson2, false);
    final List<ReportPerson> reportPeople = List.of(reportAdvisor1, reportAdvisor2);
    final ReportInput rInput = ReportInput.builder().withEngagementDate(Instant.now())
        .withDuration(120).withReportPeople(getReportPeopleInput(reportPeople)).build();
    final Report created = withCredentials(adminUser,
        t -> mutationExecutor.createReport(ReportResourceTest.FIELDS, rInput));

    // Remove testPerson2 from the position
    Integer nrDeleted = withCredentials(adminUser,
        t -> mutationExecutor.deletePersonFromPosition("", secondPosition.getUuid()));
    assertThat(nrDeleted).isEqualTo(1);

    final PositionInput mergedPositionInput = getPositionInput(firstPosition);
    mergedPositionInput.setPerson(getPersonInput(testPerson));
    mergedPositionInput.setStatus(firstPosition.getStatus());
    mergedPositionInput.setType(firstPosition.getType());

    // Try to pick the position history of the loser position
    assertThatCode(() -> {
      withCredentials(adminUser, t -> mutationExecutor.mergePositions("", secondPosition.getUuid(),
          false, mergedPositionInput));
    }).withFailMessage("Expected an Exception").isInstanceOf(Exception.class);

    // Merge the two positions
    withCredentials(adminUser, t -> mutationExecutor.mergePositions("", secondPosition.getUuid(),
        true, mergedPositionInput));

    // Check that the created report now has a reportPositionUUid = null for testPerson2
    final Report updatedReport = withCredentials(adminUser,
        t -> queryExecutor.report(ReportResourceTest.FIELDS, created.getUuid()));
    final Optional<ReportPerson> nonAuthorPerson =
        updatedReport.getReportPeople().stream().filter(rp -> !rp.getAuthor()).findFirst();
    assertThat(nonAuthorPerson).isPresent();
    assertThat(nonAuthorPerson.get().getReportPosition()).isNull();
  }
}
