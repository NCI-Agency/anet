package mil.dds.anet.views;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.UserActivity;
import mil.dds.anet.beans.recentActivity.Activity;
import mil.dds.anet.database.UserActivityDao;
import mil.dds.anet.database.cache.PersonCache;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.ResponseUtils;
import mil.dds.anet.utils.SecurityUtils;
import org.springframework.http.HttpMethod;
import org.springframework.web.filter.OncePerRequestFilter;

public class UserActivityFilter extends OncePerRequestFilter {
  private final PersonCache personCache;
  private final UserActivityDao userActivityDao;

  public UserActivityFilter(PersonCache personCache, UserActivityDao userActivityDao) {
    this.personCache = personCache;
    this.userActivityDao = userActivityDao;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
      FilterChain filterChain) throws ServletException, IOException {
    // Record activity only if the user is fully authenticated
    if (request.getUserPrincipal() != null) {
      final Person person = SecurityUtils.getPersonFromPrincipal(request.getUserPrincipal());
      if (!DaoUtils.isNewUser(person)) {
        // Set current tenant in session
        SecurityUtils.setCurrentTenant(SecurityUtils.getSession(request), person);

        // Store recent user activities in Person bean
        final Activity activity = new Activity(ResponseUtils.getRemoteAddr(request),
            ResponseUtils.getReferer(request), DaoUtils.getCurrentMinute());
        personCache.logActivitiesByPersonUuid(DaoUtils.getUuid(person), activity);
        // Store this request in the database (only once per minute)
        final Position position = person.getPosition();
        final UserActivity userActivity = new UserActivity(person.getUuid(),
            person.getCurrentTenantUuid(), position == null ? null : position.getOrganizationUuid(),
            DaoUtils.getCurrentMinute());
        userActivityDao.insert(userActivity);
      }
    }
    filterChain.doFilter(request, response);
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    // Log only requests other than GET and the activity should not be ignored
    return HttpMethod.GET.matches(request.getMethod()) || ResponseUtils.ignoreActivity(request);
  }
}
