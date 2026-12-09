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
import mil.dds.anet.test.client.Note;
import mil.dds.anet.test.client.NoteInput;
import mil.dds.anet.test.client.Person;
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

  private static final String TENANT_FIELDS =
      "{ uuid name status emailAddresses updatedAt" + " members { uuid familyName givenName } }";
  private static final String OWNED_FIELDS = "{ uuid ownerTenant { uuid name } }";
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
