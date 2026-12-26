package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.OrganizationSearchQueryInput;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionInput;
import mil.dds.anet.test.client.PositionRole;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.client.UserInput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

public class PositionPermissionTransitionTest extends AnetApplicationTest {
  private static final String POSITION_FIELDS = PositionResourceTest.FIELDS;
  private static final String PERSON_FIELDS = PersonResourceTest.FIELDS;
  private static final String CURRENT_USER_FIELDS = "{ uuid status position { uuid type } }";

  // Principals are non-user people in regular positions, not a separate PositionType.
  private enum Kind {
    ADMIN(PositionType.ADMINISTRATOR),
    SUPERUSER(PositionType.SUPERUSER),
    NORMAL(PositionType.REGULAR),
    PRINCIPAL(PositionType.REGULAR);

    private final PositionType type;

    Kind(PositionType type) {
      this.type = type;
    }
  }

  private Person subject;
  private Person advisorSubject;

  @AfterEach
  void deactivateSubject() {
    // Do not leave a test-created privileged account active in the shared test database.
    if (subject != null) {
      final Person current = readPerson(subject);
      subject = null;
      if (current.getStatus() == Status.ACTIVE) {
        current.setStatus(Status.INACTIVE);
        final Integer updated = withCredentials(adminUser,
            t -> mutationExecutor.updatePerson("", false, getPersonInput(current)));
        assertThat(updated).isOne();
      }
    }
  }

  @ParameterizedTest
  @EnumSource(value = Kind.class, names = "PRINCIPAL", mode = EnumSource.Mode.EXCLUDE)
  void removePersonRevokesPositionPrivilege(Kind kind) {
    final Organization org = createOrganization(kind);
    final Position source = createPosition(org, kind);
    final Person person = createAssignedPerson(source, kind);

    final Integer removed = withCredentials(adminUser,
        t -> mutationExecutor.deletePersonFromPosition("", source.getUuid()));
    assertThat(removed).isOne();

    assertVacated(source, person, Status.ACTIVE);
    assertPersonPosition(person, kind, null);
  }

  static Stream<Arguments> primaryTransfers() {
    final List<Kind> advisors = List.of(Kind.ADMIN, Kind.SUPERUSER, Kind.NORMAL);
    return advisors.stream().flatMap(
        source -> advisors.stream().map(destination -> Arguments.of(source, destination)));
  }

  @ParameterizedTest
  @MethodSource("primaryTransfers")
  void movingPersonPreservesTheirPrivilege(Kind sourceKind, Kind destinationKind) {
    final Organization org = createOrganization(sourceKind);
    final Position source = createPosition(org, sourceKind);
    final Position destination = createPosition(org, destinationKind);
    final Person person = createAssignedPerson(source, sourceKind);

    // Read the actual destination type before the move so each pair exercises its stated case.
    final Position before = readPosition(destination);
    assertThat(before.getType()).isEqualTo(destinationKind.type);
    assertThat(before.getPerson()).isNull();

    final Integer moved = withCredentials(adminUser,
        t -> mutationExecutor.putPersonInPosition("", getPersonInput(person), source.getUuid(),
            true, destination.getUuid()));
    assertThat(moved).isOne();

    assertVacated(source, person, Status.ACTIVE);
    final Position occupied = readPosition(destination);
    assertThat(occupied.getType()).isEqualTo(sourceKind.type);
    assertThat(occupied.getStatus()).isEqualTo(Status.ACTIVE);
    assertThat(occupied.getPerson()).isNotNull();
    assertThat(occupied.getPerson().getUuid()).isEqualTo(person.getUuid());
    assertPersonPosition(person, sourceKind, destination);
  }

  @ParameterizedTest
  @EnumSource(value = Kind.class, names = "PRINCIPAL", mode = EnumSource.Mode.EXCLUDE)
  void inactivatingPositionRevokesPrivilege(Kind kind) {
    final Organization org = createOrganization(kind);
    final Position source = createPosition(org, kind);
    final Person person = createAssignedPerson(source, kind);
    final Position current = readPosition(source);
    current.setStatus(Status.INACTIVE);

    final Integer updated = withCredentials(adminUser,
        t -> mutationExecutor.updatePosition("", false, getPositionInput(current)));
    assertThat(updated).isOne();

    assertVacated(source, person, Status.INACTIVE);
    assertPersonPosition(person, kind, null);
  }

  @ParameterizedTest
  @EnumSource(value = Kind.class, names = "PRINCIPAL", mode = EnumSource.Mode.EXCLUDE)
  void inactivatingPersonRevokesPositionPrivilege(Kind kind) {
    final Organization org = createOrganization(kind);
    final Position source = createPosition(org, kind);
    final Person person = createAssignedPerson(source, kind);
    final Person current = readPerson(person);
    current.setStatus(Status.INACTIVE);

    final Integer updated = withCredentials(adminUser,
        t -> mutationExecutor.updatePerson("", false, getPersonInput(current)));
    assertThat(updated).isOne();

    assertVacated(source, person, Status.ACTIVE);
    // Query as admin: logging in as an inactive user would reactivate their account.
    final Person inactive = readPerson(person);
    assertThat(inactive.getStatus()).isEqualTo(Status.INACTIVE);
    assertThat(inactive.getPosition()).isNull();
    subject = null;
  }

  @Test
  void removePrincipalRevokesPositionPrivilege() {
    removePersonRevokesPositionPrivilege(Kind.PRINCIPAL);
  }

  @Test
  void movingPrincipalPreservesTheirPrivilege() {
    movingPersonPreservesTheirPrivilege(Kind.PRINCIPAL, Kind.PRINCIPAL);
  }

  @Test
  void inactivatingPrincipalPositionRevokesPrivilege() {
    inactivatingPositionRevokesPrivilege(Kind.PRINCIPAL);
  }

  @Test
  void inactivatingPrincipalRevokesPositionPrivilege() {
    inactivatingPersonRevokesPositionPrivilege(Kind.PRINCIPAL);
  }

  private Organization createOrganization(Kind kind) {
    if (kind == Kind.PRINCIPAL) {
      // Follow the existing principal-position fixture convention.
      final OrganizationSearchQueryInput query =
          OrganizationSearchQueryInput.builder().withText("Ministry").build();
      final List<Organization> orgs =
          withCredentials(adminUser,
              t -> queryExecutor.organizationList(getListFields("{ uuid shortName }"), query))
              .getList();
      assertThat(orgs).isNotEmpty();
      return orgs.getFirst();
    }
    return withCredentials(adminUser, t -> mutationExecutor.createOrganization("{ uuid }",
        TestData.createAdvisorOrganizationInput(true)));
  }

  private Position createPosition(Organization org, Kind kind) {
    final PositionInput input = PositionInput.builder()
        .withName("Permission transition " + kind + " " + UUID.randomUUID())
        .withOrganization(getOrganizationInput(org)).withType(kind.type)
        .withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE).build();
    final Position position =
        withCredentials(adminUser, t -> mutationExecutor.createPosition(POSITION_FIELDS, input));
    assertThat(position.getUuid()).isNotNull();
    assertThat(position.getType()).isEqualTo(kind.type);
    return position;
  }

  private Person createAssignedPerson(Position source, Kind kind) {
    final String identifier = UUID.randomUUID().toString();
    final PersonInput input =
        PersonInput.builder().withFamilyName("Permission transition " + identifier)
            .withStatus(Status.ACTIVE).withUser(kind != Kind.PRINCIPAL).build();
    if (kind != Kind.PRINCIPAL) {
      // The dedicated identity also exists in the Keycloak test realm.
      input.setUsers(
          List.of(UserInput.builder().withDomainUsername("permissiontransition").build()));
      if (advisorSubject == null) {
        advisorSubject =
            withCredentials(adminUser, t -> mutationExecutor.createPerson(PERSON_FIELDS, input));
        subject = advisorSubject;
      } else {
        subject = readPerson(advisorSubject);
        assertThat(subject.getPosition()).isNull();
        subject.setStatus(Status.ACTIVE);
        subject.setPendingVerification(false);
        final Integer updated = withCredentials(adminUser,
            t -> mutationExecutor.updatePerson("", false, getPersonInput(subject)));
        assertThat(updated).isOne();
        subject = readPerson(advisorSubject);
      }
    } else {
      subject = withCredentials(adminUser, t -> mutationExecutor.createPerson(PERSON_FIELDS, input));
    }
    assertThat(subject.getUuid()).isNotNull();
    final Integer assigned = withCredentials(adminUser, t -> mutationExecutor
        .putPersonInPosition("", getPersonInput(subject), null, true, source.getUuid()));
    assertThat(assigned).isOne();

    // Warm the authenticated user's view before the transition, so the next read tests
    // the changed identity/position as well as the persisted position data.
    assertPersonPosition(subject, kind, source);
    return subject;
  }

  private Position readPosition(Position position) {
    return withCredentials(adminUser,
        t -> queryExecutor.position(POSITION_FIELDS, position.getUuid()));
  }

  private Person readPerson(Person person) {
    return withCredentials(adminUser, t -> queryExecutor.person(PERSON_FIELDS, person.getUuid()));
  }

  private void assertVacated(Position position, Person person, Status status) {
    final Position vacated = readPosition(position);
    assertThat(vacated.getStatus()).isEqualTo(status);
    assertThat(vacated.getType()).isEqualTo(PositionType.REGULAR);
    assertThat(vacated.getPerson()).isNull();
    assertThat(vacated.getPreviousPeople()).anySatisfy(history -> {
      assertThat(history.getPerson()).isNotNull();
      assertThat(history.getPerson().getUuid()).isEqualTo(person.getUuid());
      assertThat(history.getEndTime()).isNotNull();
    });
  }

  private void assertPersonPosition(Person person, Kind kind, Position expected) {
    final Person current = kind == Kind.PRINCIPAL ? readPerson(person)
        : withCredentials(getDomainUsername(person), t -> queryExecutor.me(CURRENT_USER_FIELDS));
    assertThat(current.getUuid()).isEqualTo(person.getUuid());
    assertThat(current.getStatus()).isEqualTo(Status.ACTIVE);
    if (expected == null) {
      assertThat(current.getPosition()).isNull();
    } else {
      assertThat(current.getPosition()).isNotNull();
      assertThat(current.getPosition().getUuid()).isEqualTo(expected.getUuid());
      assertThat(current.getPosition().getType()).isEqualTo(kind.type);
    }
  }
}
