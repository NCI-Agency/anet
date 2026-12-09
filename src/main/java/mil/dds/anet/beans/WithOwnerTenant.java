package mil.dds.anet.beans;

import graphql.GraphQLContext;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.utils.IdDataLoaderKey;
import mil.dds.anet.views.UuidFetcher;

/**
 * An entity with exactly one owning tenant.
 *
 * <p>
 * The owner is assigned by the server when the entity is created (from the validated acting tenant,
 * or derived from a related entity) and is never accepted from client input. Ordinary updates do
 * not change it.
 */
public interface WithOwnerTenant {

  String getOwnerTenantUuid();

  void setOwnerTenantUuid(String ownerTenantUuid);

  /**
   * @return the owning tenant; once loaded it is kept, so it is looked up only once
   */
  CompletableFuture<Tenant> loadOwnerTenant(GraphQLContext context);

  /**
   * @return whether this entity may (still) be persisted without an owning tenant; only pending
   *         self-onboarding users qualify
   */
  default boolean allowsUnassignedOwnerTenant() {
    return false;
  }

  /**
   * Load the owning tenant an entity holds, and keep it there.
   */
  static CompletableFuture<Tenant> load(GraphQLContext context,
      ForeignObjectHolder<Tenant> ownerTenant) {
    if (ownerTenant.hasForeignObject()) {
      return CompletableFuture.completedFuture(ownerTenant.getForeignObject());
    }
    return new UuidFetcher<Tenant>()
        .load(context, IdDataLoaderKey.TENANTS, ownerTenant.getForeignUuid()).thenApply(o -> {
          ownerTenant.setForeignObject(o);
          return o;
        });
  }
}
