package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLRootContext;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.Note;
import mil.dds.anet.beans.Person;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.NoteDao;
import mil.dds.anet.database.NoteDao.UpdateType;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.ResourceUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class NoteResource {

  private final AnetObjectEngine engine;
  private final AuditTrailDao auditTrailDao;
  private final NoteDao dao;

  public NoteResource(AnetObjectEngine engine, AuditTrailDao auditTrailDao, NoteDao dao) {
    this.engine = engine;
    this.auditTrailDao = auditTrailDao;
    this.dao = dao;
  }

  @GraphQLMutation(name = "createNote")
  public Note createNote(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "note") Note n) {
    final Person user = DaoUtils.getUserFromContext(context);
    n.setAuthorUuid(DaoUtils.getUuid(user));
    checkNotePermission(user, n.getAuthorUuid(), null, UpdateType.CREATE);
    ResourceUtils.checkAndFixNote(n);
    n.setOwnerTenantUuid(TenantUtils.getActingTenantUuid(context));
    n = dao.insert(n);

    // Log the change
    final String auditTrailUuid = auditTrailDao.logCreate(user, NoteDao.TABLE_NAME, n, null,
        Utils.getLinkedToDetails(n.getNoteRelatedObjects()));
    // Update any subscriptions
    dao.updateSubscriptions(n, auditTrailUuid, false);

    return n;
  }

  private void checkNotePermission(final Person user, final String authorUuid,
      final String ownerTenantUuid, final UpdateType updateType) {
    if (!dao.hasNotePermission(user, authorUuid, ownerTenantUuid, updateType)) {
      // Don't provide too much information, just say it is "denied"
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Permission denied");
    }
  }

  @GraphQLMutation(name = "updateNote")
  public Note updateNote(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "note") Note n,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Note original = dao.getByUuid(DaoUtils.getUuid(n));
    if (original == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Note not found");
    }
    checkNotePermission(user, original.getAuthorUuid(), original.getOwnerTenantUuid(),
        UpdateType.UPDATE);
    DaoUtils.assertObjectIsFresh(n, original, force);

    ResourceUtils.checkAndFixNote(n);
    final int numRows = dao.update(n);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process note update");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(user, NoteDao.TABLE_NAME, n, null,
        Utils.getLinkedToDetails(n.getNoteRelatedObjects()));
    // Update any subscriptions
    dao.updateSubscriptions(n, auditTrailUuid, false);

    // Return the updated note since we want to use the updatedAt field
    return n;
  }

  @GraphQLMutation(name = "deleteNote")
  public Integer deleteNote(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String noteUuid) {
    final Note n = dao.getByUuid(noteUuid);
    if (n == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Note not found");
    }
    final Person user = DaoUtils.getUserFromContext(context);
    checkNotePermission(user, n.getAuthorUuid(), n.getOwnerTenantUuid(), UpdateType.DELETE);
    n.loadNoteRelatedObjects(engine.getContext()).join();
    final int numRows = dao.delete(noteUuid);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process note delete");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logDelete(user, NoteDao.TABLE_NAME, n, null,
        Utils.getUnlinkedFromDetails(n.getNoteRelatedObjects()));
    // Update any subscriptions
    dao.updateSubscriptions(n, auditTrailUuid, true);

    // GraphQL mutations *have* to return something, so we return the number of deleted rows
    return numRows;
  }

}
