package mil.dds.anet.test.beans;

import static org.assertj.core.api.Assertions.assertThat;

import io.leangen.graphql.annotations.GraphQLInputField;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Member;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import mil.dds.anet.beans.AccessToken;
import mil.dds.anet.beans.Assessment;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.AuthorizationGroup;
import mil.dds.anet.beans.Event;
import mil.dds.anet.beans.EventSeries;
import mil.dds.anet.beans.Location;
import mil.dds.anet.beans.Note;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Report;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.WithOwnerTenant;
import mil.dds.anet.beans.mart.MartImportedReport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * TP-38: ownership transfers are not supported, so no GraphQL input may carry an owning tenant. The
 * owner is assigned by the server at creation; only a membership change moves a user's person
 * owner.
 */
class OwnerTenantNotWritableTest {

  static Stream<Class<? extends WithOwnerTenant>> ownedBeans() {
    return Stream.of(Assessment.class, Attachment.class, AuthorizationGroup.class, Event.class,
        EventSeries.class, Location.class, Note.class, Organization.class, Person.class,
        Report.class, Task.class);
  }

  /**
   * Access tokens and MART imported reports have no separate owner: the single tenant they record
   * is their owner.
   */
  static Stream<Class<?>> singleTenantBeans() {
    return Stream.of(AccessToken.class, MartImportedReport.class);
  }

  @ParameterizedTest
  @MethodSource("ownedBeans")
  void ownerTenantIsNoInputField(Class<? extends WithOwnerTenant> beanClass) {
    assertNoInputField(beanClass, "ownertenant");
  }

  @ParameterizedTest
  @MethodSource("singleTenantBeans")
  void tenantIsNoInputField(Class<?> beanClass) {
    assertNoInputField(beanClass, "tenant");
  }

  private static void assertNoInputField(Class<?> beanClass, String memberNamePart) {
    final List<AnnotatedElement> ownerMembers = new ArrayList<>();
    for (Class<?> c = beanClass; c != null && c != Object.class; c = c.getSuperclass()) {
      Stream.concat(Stream.of(c.getDeclaredFields()), Stream.of(c.getDeclaredMethods()))
          .filter(m -> ((Member) m).getName().toLowerCase().contains(memberNamePart))
          .forEach(ownerMembers::add);
    }
    assertThat(ownerMembers).as("owner members of %s", beanClass.getSimpleName()).isNotEmpty()
        .noneMatch(m -> m.isAnnotationPresent(GraphQLInputField.class));
  }
}
