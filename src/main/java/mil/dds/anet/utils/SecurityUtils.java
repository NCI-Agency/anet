package mil.dds.anet.utils;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.lang.invoke.MethodHandles;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import mil.dds.anet.beans.EmailAddress;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.PersonTenantProfile;
import mil.dds.anet.beans.User;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.PersonDao;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.StandardClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

public class SecurityUtils {

  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  private static final String CURRENT_TENANT_UUID_SESSION_ATTRIBUTE = "currentTenantUuid";

  private SecurityUtils() {}

  public static Person getPersonFromPrincipal(final Principal principal) {
    final Map<String, Object> claims = getClaimsFromPrincipal(principal);
    if (claims.isEmpty()) {
      return null;
    }
    return getPersonFromClaims(claims);
  }

  private static Map<String, Object> getClaimsFromPrincipal(final Principal principal) {
    if (principal instanceof JwtAuthenticationToken jwt) {
      return jwt.getToken().getClaims();
    } else if (principal instanceof OAuth2AuthenticationToken oauth2) {
      return oauth2.getPrincipal().getAttributes();
    }
    return Map.of();
  }

  private static Person getPersonFromClaims(final Map<String, Object> claims) {
    final PersonDao dao = ApplicationContextProvider.getEngine().getPersonDao();
    // Call non-synchronized method first
    Person person = findUser(dao, (String) claims.get(StandardClaimNames.PREFERRED_USERNAME), true);
    if (person == null) {
      // Call synchronized method
      person = findOrPrepareUser(dao, claims);
    }
    // Set current tenant in session
    setCurrentTenant(SecurityUtils.getSession(null), person);
    return person;
  }

  // Non-synchronized method, safe to run multiple times in parallel
  private static Person findUser(final PersonDao dao, final String domainUsername,
      final boolean activeUser) {
    final List<Person> p = dao.findByDomainUsername(domainUsername, activeUser);
    if (!p.isEmpty()) {
      final Person existingPerson = p.getFirst();
      logger.trace("found existing user={} by domainUsername={}", existingPerson, domainUsername);
      return existingPerson;
    }

    return null;
  }

  // Synchronized method, so we prepare/update at most one user in the face of multiple
  // simultaneous authentication requests
  private static synchronized Person findOrPrepareUser(final PersonDao dao,
      final Map<String, Object> claims) {
    final String username = (String) claims.get(StandardClaimNames.PREFERRED_USERNAME);
    final Person person = findUser(dao, username, false);
    if (person != null) {
      return updatePerson(dao, person, username);
    }

    // Not found, first time this user has ever logged in
    return preparePerson(username, (String) claims.get(StandardClaimNames.EMAIL),
        Utils.trimStringReturnNull((String) claims.get(StandardClaimNames.FAMILY_NAME)),
        Utils.trimStringReturnNull((String) claims.get(StandardClaimNames.GIVEN_NAME)));
  }

  private static Person updatePerson(final PersonDao dao, final Person person,
      final String username) {
    logger.trace("updating user={} with domainUsername={}", person, username);
    if (person.getStatus() != WithStatus.Status.ACTIVE || !Boolean.TRUE.equals(person.getUser())) {
      logger.trace("reactivating user={}", person);
      person.setStatus(WithStatus.Status.ACTIVE);
      person.setUser(true);
      person.setPendingVerification(true);
      person.setEndOfTourDate(null);
    }
    dao.updateAuthenticationDetails(person);
    final AuditTrailDao auditTrailDao = ApplicationContextProvider.getEngine().getAuditTrailDao();
    auditTrailDao.logUpdate(person, PersonDao.TABLE_NAME, person, "person has been (re)activated");
    return person;
  }

  private static Person preparePerson(final String username, final String email,
      final String familyName, String givenName) {
    final Person newPerson = new Person();
    logger.trace("preparing new user with domainUsername={} and email={}", username, email);
    newPerson.setUser(true);
    newPerson.setPendingVerification(true);
    // Copy some data from the authentication token
    newPerson.setFamilyName(familyName);
    newPerson.setGivenName(givenName);
    /*
     * Note: there's also token.getGender(), but that's not generally available in AD/LDAP, and
     * token.getPhoneNumber(), but that requires scope="openid phone" on the authentication request,
     * which is hard to accomplish with current Keycloak code.
     */

    // Copy some more data from the authentication token
    final User newUser = new User();
    newUser.setDomainUsername(username);
    newPerson.setUsers(List.of(newUser));

    if (!Utils.isEmptyOrNull(email)) {
      final EmailAddress emailAddress =
          new EmailAddress(Utils.getEmailNetworkForNotifications(), email);
      // TP-52: contact details start restricted
      final PersonTenantProfile tenantProfile = new PersonTenantProfile();
      tenantProfile.setEmailAddresses(List.of(emailAddress));
      newPerson.setTenantProfile(tenantProfile);
    }

    return newPerson;
  }

  public static void setCurrentTenant(HttpSession session, Person person) {
    if (person != null && person.getTenantUuid() != null) {
      final String currentTenantUuid = getCurrentTenantUuid(session);
      if (currentTenantUuid == null) {
        // Set current tenant in session
        setCurrentTenantUuid(session, person.getTenantUuid());
        person.setCurrentTenantUuid(person.getTenantUuid());
      } else {
        person.setCurrentTenantUuid(currentTenantUuid);
      }
    }
  }

  public static @Nullable String getCurrentTenantUuid(HttpSession session) {
    return session == null ? null
        : (String) session.getAttribute(CURRENT_TENANT_UUID_SESSION_ATTRIBUTE);
  }

  public static void setCurrentTenantUuid(HttpSession session, String uuid) {
    if (session != null) {
      session.setAttribute(CURRENT_TENANT_UUID_SESSION_ATTRIBUTE, uuid);
    }
  }

  public static HttpSession getSession(HttpServletRequest request) {
    if (request != null) {
      return request.getSession(true);
    }
    final ServletRequestAttributes requestAttributes =
        (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
    return requestAttributes == null ? null : requestAttributes.getRequest().getSession(true);
  }
}
