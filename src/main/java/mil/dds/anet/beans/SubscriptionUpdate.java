package mil.dds.anet.beans;

import com.fasterxml.jackson.annotation.JsonIgnore;
import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLIgnore;
import io.leangen.graphql.annotations.GraphQLInputField;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.IdDataLoaderKey;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.views.AbstractAnetBean;
import mil.dds.anet.views.UuidFetcher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class SubscriptionUpdate extends AbstractAnetBean {

  // annotated below
  private ForeignObjectHolder<Subscription> subscription = new ForeignObjectHolder<>();
  @GraphQLQuery
  @GraphQLInputField
  private String updatedObjectType;
  @GraphQLQuery
  @GraphQLInputField
  private String updatedObjectUuid;
  // annotated below
  private SubscribableObject updatedObject;
  @GraphQLQuery
  @GraphQLInputField
  private boolean isNote;
  @GraphQLQuery
  @GraphQLInputField
  private String auditTrailUuid;
  // annotated below
  private AuditTrail auditTrail;

  @Override
  @JsonIgnore
  @GraphQLIgnore
  public String getUuid() {
    throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
        "no UUID field on SubscriptionUpdate");
  }

  @Override
  public void setUuid(String uuid) {
    // just ignore
  }

  @Override
  @JsonIgnore
  @GraphQLIgnore
  public Instant getUpdatedAt() {
    throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
        "no updatedAt field on SubscriptionUpdate");
  }

  @Override
  public void setUpdatedAt(Instant updatedAt) {
    // just ignore
  }

  @GraphQLQuery(name = "subscription")
  public CompletableFuture<Subscription> loadSubscription(
      @GraphQLRootContext GraphQLContext context) {
    if (subscription.hasForeignObject()) {
      return CompletableFuture.completedFuture(subscription.getForeignObject());
    }
    return new UuidFetcher<Subscription>()
        .load(context, IdDataLoaderKey.SUBSCRIPTIONS, subscription.getForeignUuid())
        .thenApply(o -> {
          subscription.setForeignObject(o);
          return o;
        });
  }

  @JsonIgnore
  public void setSubscriptionUuid(String subscriptionUuid) {
    this.subscription = new ForeignObjectHolder<>(subscriptionUuid);
  }

  @JsonIgnore
  public String getSubscriptionUuid() {
    return subscription.getForeignUuid();
  }

  public void setSubscription(Subscription subscription) {
    this.subscription = new ForeignObjectHolder<>(subscription);
  }

  public Subscription getSubscription() {
    return subscription.getForeignObject();
  }

  public String getUpdatedObjectType() {
    return updatedObjectType;
  }

  public void setUpdatedObjectType(String updatedObjectType) {
    this.updatedObjectType = updatedObjectType;
  }

  public String getUpdatedObjectUuid() {
    return updatedObjectUuid;
  }

  public void setUpdatedObjectUuid(String updatedObjectUuid) {
    this.updatedObjectUuid = updatedObjectUuid;
  }

  @GraphQLQuery(name = "updatedObject")
  public CompletableFuture<SubscribableObject> loadUpdatedObject(
      @GraphQLRootContext GraphQLContext context) {
    if (updatedObject != null) {
      return CompletableFuture.completedFuture(updatedObject);
    }
    return new UuidFetcher<AbstractAnetBean>()
        .load(context, IdDataLoaderKey.valueOfTableName(updatedObjectType), updatedObjectUuid)
        .thenApply(o -> {
          updatedObject = (SubscribableObject) o;
          return updatedObject;
        });
  }

  public boolean getIsNote() {
    return isNote;
  }

  public void setIsNote(boolean isNote) {
    this.isNote = isNote;
  }

  public String getAuditTrailUuid() {
    return auditTrailUuid;
  }

  public void setAuditTrailUuid(String auditTrailUuid) {
    this.auditTrailUuid = auditTrailUuid;
  }

  @GraphQLQuery(name = "auditTrail")
  public CompletableFuture<AuditTrail> loadAuditTrail(@GraphQLRootContext GraphQLContext context) {
    if (auditTrail != null) {
      return CompletableFuture.completedFuture(auditTrail);
    }
    return new UuidFetcher<AuditTrail>().load(context, IdDataLoaderKey.AUDIT_TRAIL, auditTrailUuid)
        .thenApply(o -> {
          // History recorded for another tenant is not shown (TP-11 history)
          auditTrail =
              TenantUtils.canReadHistory(DaoUtils.getUserFromContext(context), o) ? o : null;
          return auditTrail;
        });
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || o.getClass() != this.getClass()) {
      return false;
    }
    final SubscriptionUpdate s = (SubscriptionUpdate) o;
    return Objects.equals(s.getUuid(), uuid)
        && Objects.equals(s.getSubscriptionUuid(), getSubscriptionUuid())
        && Objects.equals(s.getUpdatedObjectType(), updatedObjectType)
        && Objects.equals(s.getUpdatedObjectUuid(), updatedObjectUuid)
        && Objects.equals(s.getIsNote(), isNote) && Objects.equals(s.getCreatedAt(), createdAt)
        && Objects.equals(s.getAuditTrailUuid(), auditTrailUuid);
  }

  @Override
  public int hashCode() {
    return Objects.hash(getSubscriptionUuid(), updatedObjectType, updatedObjectUuid, isNote,
        createdAt);
  }

  @Override
  public String toString() {
    return String.format(
        "[subscriptionUuid:%s, updatedObjectType:%s, updatedObjectUuid:%s, isNote:%b]",
        getSubscriptionUuid(), updatedObjectType, updatedObjectUuid, isNote);
  }

}
