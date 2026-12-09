package mil.dds.anet.beans;

import com.fasterxml.jackson.annotation.JsonIgnore;
import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLInputField;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class EventSeries extends AbstractCommonEvent
    implements WithOwnerTenant, RelatableObject, SubscribableObject {

  // annotated below
  private List<GenericRelatedObject> hostRelatedObjects;
  // annotated below; non-GraphQL input, assigned by the server
  private ForeignObjectHolder<Tenant> ownerTenant = new ForeignObjectHolder<>();

  @GraphQLQuery(name = "hostRelatedObjects")
  public CompletableFuture<List<GenericRelatedObject>> loadHostRelatedObjects(
      @GraphQLRootContext GraphQLContext context) {
    if (hostRelatedObjects != null) {
      return CompletableFuture.completedFuture(hostRelatedObjects);
    }
    return engine().getEventSeriesDao().getRelatedObjects(context, this).thenApply(o -> {
      hostRelatedObjects = o;
      return o;
    });
  }

  @GraphQLInputField(name = "hostRelatedObjects")
  public void setHostRelatedObjects(List<GenericRelatedObject> relatedObjects) {
    this.hostRelatedObjects = relatedObjects;
  }

  public List<GenericRelatedObject> getHostRelatedObjects() {
    return hostRelatedObjects;
  }

  @Override
  @GraphQLQuery(name = "ownerTenant")
  public CompletableFuture<Tenant> loadOwnerTenant(@GraphQLRootContext GraphQLContext context) {
    return WithOwnerTenant.load(context, ownerTenant);
  }

  @Override
  @JsonIgnore
  public void setOwnerTenantUuid(String ownerTenantUuid) {
    this.ownerTenant = new ForeignObjectHolder<>(ownerTenantUuid);
  }

  @Override
  @JsonIgnore
  public String getOwnerTenantUuid() {
    return ownerTenant.getForeignUuid();
  }

  @JsonIgnore
  public Tenant getOwnerTenant() {
    return ownerTenant.getForeignObject();
  }

  @Override
  public String getObjectLabel() {
    return getName();
  }
}
