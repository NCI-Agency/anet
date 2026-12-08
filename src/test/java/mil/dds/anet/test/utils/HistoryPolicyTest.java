package mil.dds.anet.test.utils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import mil.dds.anet.beans.PersonPositionHistory;
import mil.dds.anet.utils.ResourceUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/**
 * The policy for person and position history, one test per rule.
 *
 * <p>
 * Only <em>open</em> entries (without an end time) say who is in which position now:
 * <ul>
 * <li>From the person: the open <em>primary</em> entry is the person's primary position. Without
 * one, the person has no primary position. Open non-primary entries are additional positions.</li>
 * <li>From the position: the open entry (primary or not) is the position's current person. Without
 * one, the position has no current person.</li>
 * </ul>
 * The history must agree with the current state that is stored.
 */
class HistoryPolicyTest {

  private static final String PERSON = "person";
  private static final String POSITION = "position";

  private static final String POSITION_A = "position A";
  private static final String POSITION_B = "position B";
  private static final String PERSON_A = "person A";
  private static final String PERSON_B = "person B";

  private static final String NO_PRIMARY_POSITION = null;
  private static final String NO_CURRENT_PERSON = null;

  private static final boolean PRIMARY = true;
  private static final boolean ADDITIONAL = false;

  private static final String JAN = "2020-01-01";
  private static final String MAR = "2020-03-01";
  private static final String JUN = "2020-06-01";
  private static final String SEP = "2020-09-01";

  private static final String NO_CURRENT_ENTITY =
      "There has to be a current entity based on the history.";
  private static final String EMPTY_HISTORY = "History should not be empty.";
  private static final String OVERLAP = "History entries should not overlap.";

  @Nested
  @DisplayName("Person history (the current entity is the person's primary position)")
  class PersonHistory {

    private static final String NOT_THE_PRIMARY_POSITION =
        "Last primary position history entry must be identical"
            + " to person's current primary position.";

    // Valid: the person has no primary position

    @Test
    void personWithoutPositionsIsValid() {
      assertValid(NO_PRIMARY_POSITION);
    }

    @Test
    void personWhoseEntriesHaveAllEndedHasNoPrimaryPosition() {
      assertValid(NO_PRIMARY_POSITION, // -
          ended(POSITION_A, PRIMARY, JAN, MAR), // -
          ended(POSITION_B, ADDITIONAL, MAR, JUN));
    }

    @Test
    void personWithOnlyAdditionalPositionsHasNoPrimaryPosition() {
      assertValid(NO_PRIMARY_POSITION, // -
          ended(POSITION_A, PRIMARY, JAN, MAR), // -
          open(POSITION_B, ADDITIONAL, MAR));
    }

    // Valid: the open primary entry is the person's primary position

    @Test
    void openPrimaryEntryForThePrimaryPositionIsValid() {
      assertValid(POSITION_A, // -
          ended(POSITION_B, PRIMARY, JAN, MAR), // -
          open(POSITION_A, PRIMARY, MAR));
    }

    @Test
    void additionalPositionNextToThePrimaryPositionIsValid() {
      assertValid(POSITION_A, // -
          open(POSITION_A, PRIMARY, JAN), // -
          open(POSITION_B, ADDITIONAL, MAR));
    }

    // Invalid: the person has a primary position, but no open primary entry

    @Test
    void primaryPositionWithoutHistoryIsInvalid() {
      assertInvalid(EMPTY_HISTORY, POSITION_A);
    }

    @Test
    void primaryPositionWithOnlyEndedPrimaryEntryForItIsInvalid() {
      assertInvalid(NO_CURRENT_ENTITY, POSITION_A, // -
          ended(POSITION_A, PRIMARY, JAN, MAR));
    }

    @Test
    void primaryPositionWithOnlyEndedPrimaryEntryForAnotherPositionIsInvalid() {
      assertInvalid(NO_CURRENT_ENTITY, POSITION_A, // -
          ended(POSITION_B, PRIMARY, JAN, MAR));
    }

    @Test
    void primaryPositionWithOnlyOpenAdditionalEntryForItIsInvalid() {
      assertInvalid(NO_CURRENT_ENTITY, POSITION_A, // -
          ended(POSITION_B, PRIMARY, JAN, MAR), // -
          open(POSITION_A, ADDITIONAL, MAR));
    }

    // Invalid: the open primary entry does not match the primary position

    @Test
    void openPrimaryEntryForAnotherPositionIsInvalid() {
      assertInvalid(NOT_THE_PRIMARY_POSITION, POSITION_A, // -
          open(POSITION_B, PRIMARY, JAN));
    }

    @Test
    void openPrimaryEntryWithoutPrimaryPositionIsInvalid() {
      assertInvalid(NOT_THE_PRIMARY_POSITION, NO_PRIMARY_POSITION, // -
          open(POSITION_A, PRIMARY, JAN));
    }

    @Test
    void twoOpenPrimaryEntriesAreInvalid() {
      assertInvalid(OVERLAP, POSITION_A, // -
          open(POSITION_A, PRIMARY, JAN), // -
          open(POSITION_B, PRIMARY, MAR));
    }

    // Overlap

    @Test
    void overlappingPrimaryEntriesAreInvalid() {
      assertInvalid(OVERLAP, NO_PRIMARY_POSITION, // -
          ended(POSITION_A, PRIMARY, JAN, JUN), // -
          ended(POSITION_B, PRIMARY, MAR, SEP));
    }

    @Test
    void overlappingEntriesForTheSamePositionAreInvalid() {
      assertInvalid(OVERLAP, NO_PRIMARY_POSITION, // -
          ended(POSITION_A, PRIMARY, JAN, JUN), // -
          ended(POSITION_A, ADDITIONAL, MAR, SEP));
    }

    @Test
    void additionalPositionMayOverlapWithThePrimaryPosition() {
      assertValid(NO_PRIMARY_POSITION, // -
          ended(POSITION_A, PRIMARY, JAN, JUN), // -
          ended(POSITION_B, ADDITIONAL, MAR, SEP));
    }

    private void assertValid(String primaryPosition, PersonPositionHistory... history) {
      assertValidHistory(PERSON, primaryPosition, history);
    }

    private void assertInvalid(String reason, String primaryPosition,
        PersonPositionHistory... history) {
      assertInvalidHistory(reason, PERSON, primaryPosition, history);
    }

    private PersonPositionHistory ended(String position, boolean primary, String from,
        String until) {
      return entry(position, primary, from, until);
    }

    private PersonPositionHistory open(String position, boolean primary, String from) {
      return entry(position, primary, from, null);
    }

    private PersonPositionHistory entry(String position, boolean primary, String from,
        String until) {
      final PersonPositionHistory pph = timespan(from, until);
      pph.setPositionUuid(position);
      pph.setPrimary(primary);
      return pph;
    }
  }

  @Nested
  @DisplayName("Position history (the current entity is the person holding the position)")
  class PositionHistory {

    private static final String NOT_THE_CURRENT_PERSON =
        "Last position history entry must be identical to person holding the position.";

    // Valid: the position has no current person

    @Test
    void positionWithoutHistoryIsValid() {
      assertValid(NO_CURRENT_PERSON);
    }

    @Test
    void positionWhoseEntriesHaveAllEndedHasNoCurrentPerson() {
      assertValid(NO_CURRENT_PERSON, // -
          ended(PERSON_A, PRIMARY, JAN, MAR), // -
          ended(PERSON_B, ADDITIONAL, MAR, JUN));
    }

    // Valid: the open entry is the current person, primary or not

    @Test
    void openPrimaryEntryForTheCurrentPersonIsValid() {
      assertValid(PERSON_A, // -
          ended(PERSON_B, PRIMARY, JAN, MAR), // -
          open(PERSON_A, PRIMARY, MAR));
    }

    @Test
    void openAdditionalEntryForTheCurrentPersonIsValid() {
      assertValid(PERSON_A, // -
          ended(PERSON_B, PRIMARY, JAN, MAR), // -
          open(PERSON_A, ADDITIONAL, MAR));
    }

    // Invalid: the position has a current person, but no open entry

    @Test
    void currentPersonWithoutHistoryIsInvalid() {
      assertInvalid(EMPTY_HISTORY, PERSON_A);
    }

    @Test
    void currentPersonWithOnlyEndedEntryForThemIsInvalid() {
      assertInvalid(NO_CURRENT_ENTITY, PERSON_A, // -
          ended(PERSON_A, PRIMARY, JAN, MAR));
    }

    // Invalid: the open entry does not match the current person

    @Test
    void openEntryForAnotherPersonIsInvalid() {
      assertInvalid(NOT_THE_CURRENT_PERSON, PERSON_A, // -
          open(PERSON_B, PRIMARY, JAN));
    }

    @Test
    void openEntryWithoutCurrentPersonIsInvalid() {
      assertInvalid(NOT_THE_CURRENT_PERSON, NO_CURRENT_PERSON, // -
          open(PERSON_A, ADDITIONAL, JAN));
    }

    // Overlap: a position holds one person at a time

    @Test
    void twoOpenEntriesAreInvalid() {
      assertInvalid(OVERLAP, PERSON_A, // -
          open(PERSON_A, PRIMARY, JAN), // -
          open(PERSON_B, ADDITIONAL, MAR));
    }

    @Test
    void overlappingEntriesAreInvalidEvenIfNotPrimary() {
      assertInvalid(OVERLAP, NO_CURRENT_PERSON, // -
          ended(PERSON_A, ADDITIONAL, JAN, JUN), // -
          ended(PERSON_B, ADDITIONAL, MAR, SEP));
    }

    private void assertValid(String currentPerson, PersonPositionHistory... history) {
      assertValidHistory(POSITION, currentPerson, history);
    }

    private void assertInvalid(String reason, String currentPerson,
        PersonPositionHistory... history) {
      assertInvalidHistory(reason, POSITION, currentPerson, history);
    }

    private PersonPositionHistory ended(String person, boolean primary, String from, String until) {
      return entry(person, primary, from, until);
    }

    private PersonPositionHistory open(String person, boolean primary, String from) {
      return entry(person, primary, from, null);
    }

    private PersonPositionHistory entry(String person, boolean primary, String from, String until) {
      final PersonPositionHistory pph = timespan(from, until);
      pph.setPersonUuid(person);
      pph.setPrimary(primary);
      return pph;
    }
  }

  private static void assertValidHistory(String mode, String current,
      PersonPositionHistory... history) {
    assertThatCode(() -> validate(mode, current, history)).doesNotThrowAnyException();
  }

  private static void assertInvalidHistory(String reason, String mode, String current,
      PersonPositionHistory... history) {
    assertThatThrownBy(() -> validate(mode, current, history))
        .isInstanceOf(ResponseStatusException.class).hasMessageContaining(reason);
  }

  private static void validate(String mode, String current, PersonPositionHistory... history) {
    ResourceUtils.validateHistoryInput("uuid", new ArrayList<>(List.of(history)),
        PERSON.equals(mode), current);
  }

  private static PersonPositionHistory timespan(String from, String until) {
    final PersonPositionHistory pph = new PersonPositionHistory();
    pph.setStartTime(toInstant(from));
    pph.setEndTime(until == null ? null : toInstant(until));
    return pph;
  }

  private static Instant toInstant(String date) {
    return Instant.parse(date + "T00:00:00Z");
  }
}
