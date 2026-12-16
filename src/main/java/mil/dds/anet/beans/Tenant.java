package mil.dds.anet.beans;

import com.fasterxml.jackson.annotation.JsonIgnore;
import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLInputField;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.graphql.AllowUnverifiedUsers;
import mil.dds.anet.utils.IdDataLoaderKey;
import mil.dds.anet.views.AbstractAnetBean;
import mil.dds.anet.views.UuidFetcher;

public class Tenant extends AbstractAnetBean implements RelatableObject, WithStatus {
  @GraphQLQuery
  @GraphQLInputField
  private Status status = Status.ACTIVE;
  @GraphQLQuery
  @GraphQLInputField
  private String name;
  @GraphQLQuery
  @GraphQLInputField
  private List<String> emailAddresses;
  // annotated below
  private ForeignObjectHolder<Organization> defaultApprovalOrganization =
      new ForeignObjectHolder<>();
  // annotated below
  private List<Position> administrativePositions;
  // annotated below
  private List<Person> accessRequests;
  // annotated below
  private List<Person> members;

  @Override
  @AllowUnverifiedUsers
  public String getUuid() {
    return super.getUuid();
  }

  @Override
  @AllowUnverifiedUsers
  public Status getStatus() {
    return status;
  }

  @Override
  public void setStatus(Status status) {
    this.status = status;
  }

  @AllowUnverifiedUsers
  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public List<String> getEmailAddresses() {
    return emailAddresses;
  }

  public void setEmailAddresses(List<String> emailAddresses) {
    this.emailAddresses = emailAddresses;
  }

  /**
   * The organization whose approval workflow applies to this tenant's reports when the advisor's
   * organization hierarchy within the tenant has none (TP-24).
   */
  @GraphQLQuery(name = "defaultApprovalOrganization")
  public CompletableFuture<Organization> loadDefaultApprovalOrganization(
      @GraphQLRootContext GraphQLContext context) {
    if (defaultApprovalOrganization.hasForeignObject()) {
      return CompletableFuture.completedFuture(defaultApprovalOrganization.getForeignObject());
    }
    return new UuidFetcher<Organization>()
        .load(context, IdDataLoaderKey.ORGANIZATIONS, defaultApprovalOrganization.getForeignUuid())
        .thenApply(o -> {
          defaultApprovalOrganization.setForeignObject(o);
          return o;
        });
  }

  @JsonIgnore
  public void setDefaultApprovalOrganizationUuid(String defaultApprovalOrganizationUuid) {
    this.defaultApprovalOrganization = new ForeignObjectHolder<>(defaultApprovalOrganizationUuid);
  }

  @JsonIgnore
  public String getDefaultApprovalOrganizationUuid() {
    return defaultApprovalOrganization.getForeignUuid();
  }

  @GraphQLInputField(name = "defaultApprovalOrganization")
  public void setDefaultApprovalOrganization(Organization organization) {
    this.defaultApprovalOrganization = new ForeignObjectHolder<>(organization);
  }

  public Organization getDefaultApprovalOrganization() {
    return defaultApprovalOrganization.getForeignObject();
  }

  @GraphQLQuery(name = "administrativePositions")
  public CompletableFuture<List<Position>> loadAdministrativePositions(
      @GraphQLRootContext GraphQLContext context) {
    if (administrativePositions != null) {
      return CompletableFuture.completedFuture(administrativePositions);
    }
    return engine().getTenantDao().getAdministrativePositionsForTenant(context, uuid)
        .thenApply(o -> {
          administrativePositions = o;
          return o;
        });
  }

  public List<Position> getAdministrativePositions() {
    return administrativePositions;
  }

  @GraphQLInputField(name = "administrativePositions")
  public void setAdministrativePositions(List<Position> positions) {
    this.administrativePositions = positions;
  }

  @GraphQLQuery(name = "accessRequests")
  public CompletableFuture<List<Person>> loadAccessRequests(
      @GraphQLRootContext GraphQLContext context) {
    if (accessRequests != null) {
      return CompletableFuture.completedFuture(accessRequests);
    }
    return engine().getTenantDao().getAccessRequestsForTenant(context, uuid).thenApply(o -> {
      accessRequests = o;
      return o;
    });
  }

  public List<Person> getAccessRequests() {
    return accessRequests;
  }

  @GraphQLInputField(name = "accessRequests")
  public void setAccessRequests(List<Person> accessRequests) {
    this.accessRequests = accessRequests;
  }

  @GraphQLQuery(name = "members")
  public CompletableFuture<List<Person>> loadMembers(@GraphQLRootContext GraphQLContext context) {
    if (members != null) {
      return CompletableFuture.completedFuture(members);
    }
    return engine().getTenantDao().getMembersForTenant(context, uuid).thenApply(o -> {
      members = o;
      return o;
    });
  }

  public List<Person> getMembers() {
    return members;
  }

  @GraphQLInputField(name = "members")
  public void setMembers(List<Person> members) {
    this.members = members;
  }
}
