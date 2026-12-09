package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.GenericRelatedObjectInput;
import mil.dds.anet.test.client.Location;
import mil.dds.anet.test.client.LocationInput;
import mil.dds.anet.test.client.Note;
import mil.dds.anet.test.client.NoteInput;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.Report;
import mil.dds.anet.test.client.ReportInput;
import mil.dds.anet.test.client.Tenant;
import mil.dds.anet.test.client.TenantInput;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class TenantOwnershipTest extends AnetApplicationTest {

  private static final String INITIAL_TENANT = "Tenant #1";
  private static final String ACTIVE_TENANT = "Department Q";
  private static final String INACTIVE_TENANT = "Test Facility";
  // A base-data user that is otherwise not used by the server-side tests
  private static final String MOVING_USER = "dwight";
  // An ANET administrator who is otherwise not used by these tests
  private static final String OTHER_ADMIN = "michael";

  private static final String TENANT_FIELDS =
      "{ uuid name status emailAddresses updatedAt" + " members { uuid familyName givenName } }";
  private static final String OWNED_FIELDS = "{ uuid ownerTenant { uuid name } }";
  private static final String LOCATION_FIELDS =
      "{ uuid name status type lat lng updatedAt ownerTenant { uuid name } }";
  private static final String PERSON_OWNED_FIELDS = "{ uuid user ownerTenant { uuid name } }";

  @Test
  void testNewRecordsAreOwnedByActingTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);

    final Location location = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(OWNED_FIELDS, TestData.createLocationInput("Owned location", 50.1, 5.1)));
    assertOwner(location.getOwnerTenant(), initialTenant);

    final Note note = withCredentials(jackUser, t -> mutationExecutor.createNote(OWNED_FIELDS,
        createNoteInput("Owned note", "locations", location.getUuid())));
    assertOwner(note.getOwnerTenant(), initialTenant);

    // Existing (backfilled) records belong to the initial tenant as well
    final Person jack = withCredentials(jackUser, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(jack.getOwnerTenant(), initialTenant);
  }

  @Test
  void testActingTenantFollowsMembership() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Tenant inactiveTenant = getTenant(INACTIVE_TENANT);
    final Person user = withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(user.getOwnerTenant(), initialTenant);

    try {
      // Move the user: membership and person owner change together
      updateMembers(activeTenant, user, true);
      final Person moved = withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
      assertOwner(moved.getOwnerTenant(), activeTenant);

      // New records are owned by the new membership tenant
      final Note note = withCredentials(MOVING_USER, t -> mutationExecutor.createNote(OWNED_FIELDS,
          createNoteInput("Moved note", "people", user.getUuid())));
      assertOwner(note.getOwnerTenant(), activeTenant);

      // Without a membership the user is treated as unverified and cannot create records
      updateMembers(activeTenant, user, false);
      final Note unassignedNote = withCredentials(MOVING_USER, t -> mutationExecutor
          .createNote(OWNED_FIELDS, createNoteInput("Unassigned note", "people", user.getUuid())));
      assertThat(unassignedNote).isNull();
      // Nor with a membership of an inactive tenant
      updateMembers(inactiveTenant, user, true);
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.createNote(OWNED_FIELDS,
              createNoteInput("Inactive tenant note", "people", user.getUuid()))));
    } finally {
      // Restore the original membership
      updateMembers(initialTenant, user, true);
    }
    final Person restored =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(restored.getOwnerTenant(), initialTenant);
  }

  @Test
  void testAdministratorsActWithinTheirTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final Person movingUser = withCredentials(MOVING_USER,
        t -> queryExecutor.me("{ uuid familyName givenName user ownerTenant { uuid } }"));

    // Records of the initial tenant
    final Location location1 = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(LOCATION_FIELDS, TestData.createLocationInput("Admin scope 1", 50.2, 5.2)));
    final Location location2 = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(LOCATION_FIELDS, TestData.createLocationInput("Admin scope 2", 50.3, 5.3)));
    // Shared with the user's tenant, as the client does
    final ReportInput reportInput = ReportInput.builder().withIntent("Admin scope draft report")
        .withReportPeople(getReportPeopleInput(List.of(personToReportAuthor(getJackJackson()))))
        .withTenants(List.of(getTenantInput(initialTenant))).build();
    final Report draft =
        withCredentials(jackUser, t -> mutationExecutor.createReport(OWNED_FIELDS, reportInput));
    final PersonInput movingUserInput = PersonInput.builder().withUuid(movingUser.getUuid())
        .withFamilyName(movingUser.getFamilyName()).withGivenName(movingUser.getGivenName())
        .withUser(true).build();
    final LocationInput location1Input = getLocationInput(location1);

    try {
      // Move the other administrator to Department Q; they now act for that tenant
      updateMembers(activeTenant, otherAdmin, true);

      // Being an ANET administrator does not allow changing or merging the initial tenant's records
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updateLocation("", true, location1Input)));
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.mergeLocations("", location2.getUuid(), location1Input)));
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updatePerson("", true, movingUserInput)));

      // Records of Department Q are out of reach of the initial tenant's administrator
      final Location location3 =
          withCredentials(OTHER_ADMIN, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
              TestData.createLocationInput("Admin scope 3", 50.4, 5.4)));
      assertOwner(location3.getOwnerTenant(), activeTenant);
      final LocationInput location3Input = getLocationInput(location3);
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.updateLocation("", true, location3Input)));
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.mergeLocations("", location3.getUuid(), location1Input)));
      final Integer nrUpdated = withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updateLocation("", true, location3Input));
      assertThat(nrUpdated).isOne();

      // The initial tenant's administrator can see its draft report
      final Report seen =
          withCredentials(adminUser, t -> queryExecutor.report(OWNED_FIELDS, draft.getUuid()));
      assertOwner(seen.getOwnerTenant(), initialTenant);
    } finally {
      // Restore the original membership
      updateMembers(initialTenant, otherAdmin, true);
      withCredentials(adminUser, t -> mutationExecutor.deleteReport("", draft.getUuid()));
    }
    final Person restored =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(restored.getOwnerTenant(), initialTenant);
  }

  private Tenant getTenant(String name) {
    return withCredentials(adminUser, t -> queryExecutor.tenantList(TENANT_FIELDS)).stream()
        .filter(tenant -> name.equals(tenant.getName())).findFirst().orElseThrow();
  }

  private void updateMembers(Tenant tenant, Person person, boolean add) {
    final Tenant current = getTenant(tenant.getName());
    final List<Person> members = new ArrayList<>(current.getMembers());
    members.removeIf(p -> p.getUuid().equals(person.getUuid()));
    if (add) {
      members.add(person);
    }
    current.setMembers(members);
    final TenantInput input = getTenantInput(current);
    final Integer nrUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updateTenant("", true, input));
    assertThat(nrUpdated).isOne();
  }

  private static NoteInput createNoteInput(String text, String relatedObjectType,
      String relatedObjectUuid) {
    return NoteInput.builder().withText(text)
        .withNoteRelatedObjects(
            List.of(GenericRelatedObjectInput.builder().withRelatedObjectType(relatedObjectType)
                .withRelatedObjectUuid(relatedObjectUuid).build()))
        .build();
  }

  private static void assertOwner(Tenant owner, Tenant expected) {
    assertThat(owner).isNotNull();
    assertThat(owner.getUuid()).isEqualTo(expected.getUuid());
  }

  private static void expectError(Class<? extends Throwable> expected, Supplier<?> action) {
    try {
      action.get();
      fail("Expected " + expected.getSimpleName());
    } catch (Exception e) {
      final Throwable rootCause = ExceptionUtils.getRootCause(e);
      if (!expected.isInstance(rootCause)) {
        fail("Expected " + expected.getSimpleName() + " but got " + rootCause, e);
      }
    }
  }
}
