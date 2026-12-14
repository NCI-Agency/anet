package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.util.List;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.client.AdminSetting;
import mil.dds.anet.test.client.AdminSettingInput;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.RecentActivities;
import mil.dds.anet.utils.AnetConstants;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AdminResourceTest extends AnetApplicationTest {

  @Autowired
  private PersonDao personDao;

  @Test
  void saveAdminPermissionTest() {
    saveSettings(admin);
  }

  @Test
  void saveAnetAdminPermissionTest() {
    saveSettings(anetAdmin);
  }

  @Test
  void saveSuperuserPermissionTest() {
    saveSettings(getSuperuser());
  }

  @Test
  void saveRegularUserPermissionTest() {
    saveSettings(getRegularUser());
  }

  @Test
  void clearCacheAdminTest() {
    clearCache(admin);
  }

  @Test
  void clearCacheAnetAdminTest() {
    clearCache(anetAdmin);
  }

  @Test
  void clearCacheRegularUserTest() {
    clearCache(getRegularUser());
  }

  @Test
  void clearCacheSuperuserTest() {
    clearCache(getSuperuser());
  }

  @Test
  void reloadDictionaryAdminTest() {
    reloadDictionary(admin);
  }

  @Test
  void reloadDictionaryAnetAdminTest() {
    reloadDictionary(anetAdmin);
  }

  @Test
  void reloadDictionaryRegularUserTest() {
    reloadDictionary(getRegularUser());
  }

  @Test
  void recentActivitiesSuperuserTest() {
    recentActivities(getSuperuser());
  }

  @Test
  void recentActivitiesAdminTest() {
    recentActivities(admin);
  }

  @Test
  void recentActivitiesAnetAdminTest() {
    recentActivities(anetAdmin);
  }

  @Test
  void recentActivitiesRegularUserTest() {
    recentActivities(getRegularUser());
  }

  private void saveSettings(Person user) {
    final Position position = user.getPosition();
    final boolean isPlatformAdmin = position.getType() == PositionType.PLATFORM_ADMINISTRATOR;

    final List<AdminSetting> settings =
        withCredentials(getDomainUsername(user), t -> queryExecutor.adminSettings("{ key value }"));
    final List<AdminSettingInput> input = settings.stream()
        .map(
            as -> AdminSettingInput.builder().withKey(as.getKey()).withValue(as.getValue()).build())
        .toList();

    try {
      final Integer nrUpdated = withCredentials(getDomainUsername(user),
          t -> mutationExecutor.saveAdminSettings("", input));
      if (isPlatformAdmin) {
        assertThat(nrUpdated).isEqualTo(input.size());
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isPlatformAdmin) {
        fail("Unexpected Exception", expectedException);
      }
    }
  }

  private void clearCache(Person user) {
    final boolean isPlatformAdmin =
        user.getPosition().getType() == PositionType.PLATFORM_ADMINISTRATOR;

    // Cache a person
    personDao.findByDomainUsername(getDomainUsername(user), true);

    try {
      final String result =
          withCredentials(getDomainUsername(user), t -> mutationExecutor.clearCache(""));
      if (isPlatformAdmin) {
        assertThat(result).isEqualTo(AnetConstants.USERCACHE_MESSAGE);
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isPlatformAdmin) {
        fail("Unexpected Exception", expectedException);
      }
    }
  }

  private void reloadDictionary(Person user) {
    final boolean isPlatformAdmin =
        user.getPosition().getType() == PositionType.PLATFORM_ADMINISTRATOR;

    try {
      final String result =
          withCredentials(getDomainUsername(user), t -> mutationExecutor.reloadDictionary(""));
      if (isPlatformAdmin) {
        assertThat(result).isEqualTo(AnetConstants.DICTIONARY_RELOAD_SUCCEEDED_MESSAGE);
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isPlatformAdmin) {
        fail("Unexpected Exception", expectedException);
      }
    }
  }

  private void recentActivities(Person user) {
    final String recentActivityFields =
        "user { uuid rank familyName givenName } activity { time ip request }";
    final String fields =
        String.format("{ byActivity { %1$s } byUser { %1$s } }", recentActivityFields);
    // ANET administrators only see the activities of their own tenant
    final PositionType positionType = user.getPosition().getType();
    final boolean isAdmin = positionType == PositionType.ADMINISTRATOR
        || positionType == PositionType.PLATFORM_ADMINISTRATOR;

    try {
      final RecentActivities recentActivities =
          withCredentials(getDomainUsername(user), t -> queryExecutor.recentActivities(fields));
      if (isAdmin) {
        assertThat(recentActivities.getByUser()).isNotEmpty();
        assertThat(recentActivities.getByActivity()).isNotEmpty();
      } else {
        fail("Expected an Exception");
      }
    } catch (Exception expectedException) {
      if (isAdmin) {
        fail("Unexpected Exception", expectedException);
      }
    }
  }

}
