package mil.dds.anet.database;

/**
 * A kind of record that refers to a merged record and that a merge redirects to the survivor (or
 * removes). The SQL selects, as {@code owner}, the owning tenant of each such record that refers to
 * {@code :uuid}. A merge must not change records of another tenant (TP-40), so these references are
 * checked before anything is changed.
 *
 * @param label what the referring records are, for the error message
 * @param ownerSql the owning tenants of the referring records
 */
public record ForeignReference(String label, String ownerSql) {

  /** Notes, assessments, attachments, communities and reports that list a record as related. */
  public static final ForeignReference RELATED_NOTES =
      linked("notes", "noteRelatedObjects", "noteUuid", "relatedObjectUuid", "notes");
  public static final ForeignReference RELATED_ASSESSMENTS = linked("assessments",
      "assessmentRelatedObjects", "assessmentUuid", "relatedObjectUuid", "assessments");
  public static final ForeignReference RELATED_ATTACHMENTS = linked("attachments",
      "attachmentRelatedObjects", "attachmentUuid", "relatedObjectUuid", "attachments");
  public static final ForeignReference RELATED_COMMUNITIES =
      linked("communities", "authorizationGroupRelatedObjects", "authorizationGroupUuid",
          "relatedObjectUuid", "authorizationGroups");
  public static final ForeignReference REPORT_AUTHORIZED_MEMBERS =
      linked("reports", "reportAuthorizedMembers", "reportUuid", "relatedObjectUuid", "reports");

  /** Records of {@code ownerTable} that refer by their own column. */
  public static ForeignReference owned(String label, String ownerTable, String referenceColumn) {
    return owned(label, ownerTable, referenceColumn, "ownerTenantUuid");
  }

  /**
   * Records of {@code ownerTable} that refer by their own column, owned per {@code tenantColumn}.
   */
  public static ForeignReference owned(String label, String ownerTable, String referenceColumn,
      String tenantColumn) {
    return new ForeignReference(label,
        String.format("SELECT \"%3$s\" AS owner FROM \"%1$s\" WHERE \"%2$s\" = :uuid", ownerTable,
            referenceColumn, tenantColumn));
  }

  /** Records of {@code ownerTable} that refer through the link table {@code linkTable}. */
  public static ForeignReference linked(String label, String linkTable, String ownerColumn,
      String referenceColumn, String ownerTable) {
    return new ForeignReference(label,
        String.format(
            "SELECT o.\"ownerTenantUuid\" AS owner FROM \"%1$s\" l"
                + " JOIN \"%4$s\" o ON o.uuid = l.\"%2$s\" WHERE l.\"%3$s\" = :uuid",
            linkTable, ownerColumn, referenceColumn, ownerTable));
  }

  /** Positions that refer by their own column; a position belongs to its organization's tenant. */
  public static ForeignReference positions(String label, String referenceColumn) {
    return new ForeignReference(label,
        String.format("SELECT o.\"ownerTenantUuid\" AS owner FROM positions p"
            + " JOIN organizations o ON o.uuid = p.\"organizationUuid\" WHERE p.\"%1$s\" = :uuid",
            referenceColumn));
  }

  /** Positions that refer through the link table {@code linkTable}. */
  public static ForeignReference linkedPositions(String label, String linkTable,
      String positionColumn, String referenceColumn) {
    return new ForeignReference(label,
        String.format("SELECT o.\"ownerTenantUuid\" AS owner FROM \"%1$s\" l"
            + " JOIN positions p ON p.uuid = l.\"%2$s\""
            + " JOIN organizations o ON o.uuid = p.\"organizationUuid\" WHERE l.\"%3$s\" = :uuid",
            linkTable, positionColumn, referenceColumn));
  }
}
