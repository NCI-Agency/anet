package mil.dds.anet.utils;

import graphql.GraphQLContext;
import java.security.Principal;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import mil.dds.anet.beans.AuthorizationGroup;
import mil.dds.anet.beans.Person;
import mil.dds.anet.resources.PersonResource;

/**
 * What a principal may see of the tenant profiles of others (TP-52); public profiles are visible to
 * all. A tenant profile is visible only within the tenant that owns the person, and each field
 * there only to the members of the tenant's own authorized communities, to the person themselves
 * and to those who may edit them.
 *
 * @param principal the user, or the access token of a web service
 * @param actingTenantUuid the tenant the principal acts for, or null when they have none
 * @param visibleInTenant the data the principal may see of everybody in that tenant
 * @param mayEditByPersonUuid whether the principal may edit a person, determined once per person:
 *        several fields of the same person ask for it
 */
public record PersonalDataAccess(Principal principal, String actingTenantUuid,
    Set<PersonalData> visibleInTenant, Map<String, Boolean> mayEditByPersonUuid) {

  public static PersonalDataAccess of(Principal principal) {
    final String actingTenantUuid = TenantUtils.findActingTenantUuid(principal);
    final Set<PersonalData> visibleInTenant = EnumSet.noneOf(PersonalData.class);
    if (actingTenantUuid != null) {
      final Set<String> ownCommunityUuids = getOwnCommunityUuids(principal, actingTenantUuid);
      Arrays.stream(PersonalData.values()).filter(data -> {
        final var authorizationGroupUuids = data.getAuthorizationGroupUuids();
        return authorizationGroupUuids == null
            || DaoUtils.isInAuthorizationGroup(ownCommunityUuids, authorizationGroupUuids);
      }).forEach(visibleInTenant::add);
    }
    return new PersonalDataAccess(principal, actingTenantUuid, visibleInTenant,
        new ConcurrentHashMap<>());
  }

  /**
   * @return the access of the principal of a request, determined only once per request
   */
  public static PersonalDataAccess of(GraphQLContext context) {
    final PersonalDataAccess known = context.get(PersonalDataAccess.class);
    if (known != null) {
      return known;
    }
    final PersonalDataAccess access = of(DaoUtils.getPrincipalFromContext(context));
    context.put(PersonalDataAccess.class, access);
    return access;
  }

  // A community gives access only to the data of the tenant it belongs to
  private static Set<String> getOwnCommunityUuids(Principal principal, String tenantUuid) {
    if (!(principal instanceof Person user)) {
      return Set.of();
    }
    return user.loadAuthorizationGroups().stream()
        .filter(ag -> tenantUuid.equals(ag.getOwnerTenantUuid())).map(AuthorizationGroup::getUuid)
        .collect(Collectors.toSet());
  }

  /**
   * @return whether the principal may see that this person has a tenant profile at all
   */
  public boolean canSeeTenantProfile(Person person) {
    return isInTenant(person) || mayEdit(person);
  }

  /**
   * @return whether the principal may see this data in the tenant profile of the person
   */
  public boolean canSee(Person person, PersonalData data) {
    return visibleInTenant.contains(data) && isInTenant(person) || mayEdit(person);
  }

  private boolean isInTenant(Person person) {
    return actingTenantUuid != null && actingTenantUuid.equals(person.getOwnerTenantUuid());
  }

  private boolean mayEdit(Person person) {
    if (!(principal instanceof Person user)) {
      return false;
    }
    if (person.getUuid() == null) {
      return PersonResource.hasPermission(user, person);
    }
    return mayEditByPersonUuid.computeIfAbsent(person.getUuid(),
        uuid -> PersonResource.hasPermission(user, person));
  }
}
