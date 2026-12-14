package mil.dds.anet.database;

import java.util.List;
import java.util.stream.Collectors;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.AbstractSearchQuery;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.AbstractAnetBean;
import org.jdbi.v3.core.Handle;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

public abstract class AnetBaseDao<T extends AbstractAnetBean, S extends AbstractSearchQuery<?>>
    extends AbstractDao implements IAnetDao<T> {

  protected AnetBaseDao(final DatabaseHandler databaseHandler) {
    super(databaseHandler);
  }

  @Transactional
  @Override
  public T insert(T obj) {
    DaoUtils.setInsertFields(obj);
    return insertInternal(obj);
  }

  @Transactional
  @Override
  public int update(T obj) {
    DaoUtils.setUpdateFields(obj);
    return updateInternal(obj);
  }

  @Transactional
  @Override
  public int delete(String uuid) {
    return deleteInternal(uuid);
  }

  @Override
  public int deleteInternal(String uuid) {
    throw new UnsupportedOperationException();
  }

  public AnetBeanList<T> search(S query) {
    throw new UnsupportedOperationException();
  }

  // Some convenience functions for merging objects

  /**
   * TP-40: a merge redirects (or removes) the references to the merged record. It must not change
   * records of another tenant that way, so it is refused, before anything is changed, while records
   * of another tenant than the merged record's own refer to it; they need to be reconciled first.
   */
  protected void assertNoForeignReferences(String tableName, String uuid,
      List<ForeignReference> references) {
    assertNoForeignReferences(tableName, uuid, uuid, references);
  }

  /**
   * As above, for a merged record that has no owner itself (TP-51): the records that refer to it
   * must then belong to the tenant of the survivor, given as {@code ownerUuid}.
   */
  protected void assertNoForeignReferences(String tableName, String uuid, String ownerUuid,
      List<ForeignReference> references) {
    final Handle handle = getDbHandle();
    try {
      final String ownerSql = PositionDao.TABLE_NAME.equals(tableName)
          ? "SELECT o.\"ownerTenantUuid\" FROM positions p"
              + " JOIN organizations o ON o.uuid = p.\"organizationUuid\" WHERE p.uuid = :uuid"
          : "SELECT \"ownerTenantUuid\" FROM \"" + tableName + "\" WHERE uuid = :uuid";
      final String ownerTenantUuid = handle.createQuery("/* mergeOwnerTenant */ " + ownerSql)
          .bind("uuid", ownerUuid).mapTo(String.class).findOne().orElse(null);
      final String foreign = references.stream()
          .filter(r -> handle
              .createQuery("/* mergeForeignReferences */ SELECT EXISTS (SELECT 1 FROM ("
                  + r.ownerSql() + ") r WHERE r.owner IS DISTINCT FROM :ownerTenantUuid)")
              .bind("uuid", uuid).bind("ownerTenantUuid", ownerTenantUuid).mapTo(Boolean.class)
              .one())
          .map(ForeignReference::label).distinct().collect(Collectors.joining(", "));
      if (!foreign.isEmpty()) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "This merge would change records of another tenant (" + foreign
                + "); they must be reconciled first");
      }
    } finally {
      closeDbHandle(handle);
    }
  }

  protected void updateForMerge(String tableName, String fieldName, String winnerUuid,
      String loserUuid) {
    final Handle handle = getDbHandle();
    try {
      final String sqlUpdateFormat =
          "UPDATE \"%1$s\" SET \"%2$s\" = :winnerUuid WHERE \"%2$s\" = :loserUuid";
      handle.createUpdate(String.format(sqlUpdateFormat, tableName, fieldName))
          .bind("winnerUuid", winnerUuid).bind("loserUuid", loserUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  protected void updateM2mForMerge(String tableName, String mainObjectFieldName,
      String relatedObjectFieldName, String winnerUuid, String loserUuid) {
    final Handle handle = getDbHandle();
    try {
      // update m2m objects where we don't already have the same object for the winnerUuid
      final String sqlUpdateFormat = "UPDATE \"%1$s\" SET \"%3$s\" = :winnerUuid"
          + " WHERE \"%3$s\" = :loserUuid AND \"%2$s\" NOT IN ("
          + "SELECT \"%2$s\" FROM \"%1$s\" WHERE \"%3$s\" = :winnerUuid)";
      handle
          .createUpdate(String.format(sqlUpdateFormat, tableName, mainObjectFieldName,
              relatedObjectFieldName))
          .bind("winnerUuid", winnerUuid).bind("loserUuid", loserUuid).execute();

      // now delete obsolete m2m objects for the loserUuid
      deleteForMerge(tableName, relatedObjectFieldName, loserUuid);
    } finally {
      closeDbHandle(handle);
    }
  }

  protected int deleteForMerge(String tableName, String fieldName, String loserUuid) {
    final String sqlDeleteFormat = "DELETE FROM \"%1$s\" WHERE \"%2$s\" = :loserUuid";
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate(String.format(sqlDeleteFormat, tableName, fieldName))
          .bind("loserUuid", loserUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  // For testing purposes only!
  @Transactional
  public int _deleteByUuid(String tableName, String fieldName, String uuid) {
    return deleteForMerge(tableName, fieldName, uuid);

  }

  protected List<String> getEmailAddressesBasedOnPreference(List<String> peopleUuids,
      String preferenceName, String preferenceCategory) {
    // Returns email addresses of the people that opted for this preference (or when the preference
    // default value is TRUE)
    final Handle handle = getDbHandle();
    final String peopleUuidsParam = "peopleUuids";
    final String preferenceNameParam = "preferenceNameParam";
    final String preferenceCategoryParam = "preferenceCategoryParam";
    final String emailNetworkParam = "emailNetwork";
    try {
      return handle.createQuery("/* getEmailAddressesBasedOnPreference */"
          // For each of them, the address in their tenant profile takes precedence
          + " SELECT DISTINCT ea.address FROM (SELECT DISTINCT ON (pea.\"personUuid\") pea.*"
          + " FROM (" + PersonTenantProfileDao.ALL_EMAIL_ADDRESSES_SQL + ") pea"
          + " WHERE pea.network = :" + emailNetworkParam + " AND pea.\"personUuid\" IN (<"
          + peopleUuidsParam + ">) ORDER BY pea.\"personUuid\", pea.\"isPublic\") ea"
          + " JOIN preferences pref ON pref.name = :" + preferenceNameParam
          + " AND pref.category = :" + preferenceCategoryParam
          + " LEFT JOIN \"peoplePreferences\" pp"
          + " ON pp.\"preferenceUuid\" = pref.uuid AND pp.\"personUuid\" = ea.\"personUuid\""
          + " WHERE ( (pp.\"personUuid\" IS NULL AND UPPER(pref.\"defaultValue\") = 'TRUE')"
          + " OR (UPPER(pp.value) = 'TRUE') )").bindList(peopleUuidsParam, peopleUuids)
          .bind(preferenceNameParam, preferenceName)
          .bind(preferenceCategoryParam, preferenceCategory)
          .bind(emailNetworkParam, Utils.getEmailNetworkForNotifications()).mapTo(String.class)
          .list();
    } finally {
      closeDbHandle(handle);
    }
  }

  protected AnetDictionary dict() {
    return ApplicationContextProvider.getDictionary();
  }

  protected AnetObjectEngine engine() {
    return ApplicationContextProvider.getEngine();
  }
}
