package mil.dds.anet.beans;

import com.fasterxml.jackson.annotation.JsonIgnore;
import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLIgnore;
import io.leangen.graphql.annotations.GraphQLInputField;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.graphql.AllowUnverifiedUsers;
import mil.dds.anet.graphql.RestrictPersonalData;
import mil.dds.anet.utils.PersonalData;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.AbstractAnetBean;

/**
 * What the tenant that owns a person records about them for itself only, next to what is public in
 * {@link Person} (TP-52). It stays with the person when they move to another tenant.
 */
public class PersonTenantProfile extends AbstractAnetBean {
  @GraphQLQuery
  @GraphQLInputField
  private String biography;
  @GraphQLQuery
  @GraphQLInputField
  private List<PhoneNumber> phoneNumber;
  // annotated below
  private List<EmailAddress> emailAddresses;

  // non-GraphQL
  private Person person;
  private String personUuid;

  @AllowUnverifiedUsers
  @RestrictPersonalData(PersonalData.BIOGRAPHY)
  public String getBiography() {
    return biography;
  }

  public void setBiography(String biography) {
    this.biography = Utils.trimStringReturnNull(biography);
  }

  @AllowUnverifiedUsers
  @RestrictPersonalData(PersonalData.PHONE_NUMBER)
  public List<PhoneNumber> getPhoneNumber() {
    return phoneNumber;
  }

  public void setPhoneNumber(List<PhoneNumber> phoneNumber) {
    this.phoneNumber = Person.withoutEmptyPhoneNumbers(phoneNumber);
  }

  @GraphQLQuery(name = "emailAddresses")
  @AllowUnverifiedUsers
  @RestrictPersonalData(PersonalData.EMAIL_ADDRESSES)
  public CompletableFuture<List<EmailAddress>> loadEmailAddresses(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "network") String network) {
    final CompletableFuture<List<EmailAddress>> allEmailAddresses;
    if (emailAddresses != null) {
      allEmailAddresses = CompletableFuture.completedFuture(emailAddresses);
    } else if (uuid == null) {
      // Nothing has been recorded yet
      allEmailAddresses = CompletableFuture.completedFuture(List.of());
    } else {
      allEmailAddresses = engine().getEmailAddressDao()
          .getEmailAddressesForRelatedObject(context, uuid).thenApply(o -> {
            emailAddresses = o;
            return o;
          });
    }
    return allEmailAddresses.thenApply(l -> Utils.isEmptyOrNull(network) ? l
        : l.stream().filter(ea -> network.equals(ea.getNetwork())).toList());
  }

  public List<EmailAddress> getEmailAddresses() {
    return emailAddresses;
  }

  @GraphQLInputField(name = "emailAddresses")
  public void setEmailAddresses(List<EmailAddress> emailAddresses) {
    this.emailAddresses = emailAddresses;
  }

  /**
   * @return the person this is about, which determines who can see it
   */
  @JsonIgnore
  @GraphQLIgnore
  public Person getPerson() {
    return person;
  }

  @JsonIgnore
  @GraphQLIgnore
  public void setPerson(Person person) {
    this.person = person;
  }

  @JsonIgnore
  @GraphQLIgnore
  public String getPersonUuid() {
    return personUuid;
  }

  @JsonIgnore
  @GraphQLIgnore
  public void setPersonUuid(String personUuid) {
    this.personUuid = personUuid;
  }
}
