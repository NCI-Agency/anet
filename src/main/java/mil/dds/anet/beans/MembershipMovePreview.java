package mil.dds.anet.beans;

import io.leangen.graphql.annotations.GraphQLQuery;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * The consequences of a user joining another tenant (TP-03, TP-11): attachments used only by the
 * person move along with them, and the person's use of attachments that are also used elsewhere is
 * removed.
 */
public class MembershipMovePreview {

  private final List<AttachmentDetachment> transfers;
  private final List<AttachmentDetachment> detachments;

  public MembershipMovePreview(List<AttachmentDetachment> transfers,
      List<AttachmentDetachment> detachments) {
    this.transfers = List.copyOf(transfers);
    this.detachments = List.copyOf(detachments);
  }

  /**
   * @return the person's attachment links and avatar whose attachment moves to the new tenant,
   *         because the person is its only user
   */
  @GraphQLQuery
  public List<AttachmentDetachment> getTransfers() {
    return transfers;
  }

  /**
   * @return the person's attachment links and avatar that are removed, because the attachment is
   *         also used elsewhere and stays with its tenant
   */
  @GraphQLQuery
  public List<AttachmentDetachment> getDetachments() {
    return detachments;
  }

  public boolean isEmpty() {
    return transfers.isEmpty() && detachments.isEmpty();
  }

  /**
   * @return the value to pass to the approval to acknowledge exactly these consequences
   */
  @GraphQLQuery
  public String getAcknowledgement() {
    try {
      final MessageDigest digest = MessageDigest.getInstance("SHA-256");
      Stream
          .concat(transfers.stream().map(t -> "transfer:" + t.getKey()),
              detachments.stream().map(d -> "detach:" + d.getKey()))
          .sorted().forEach(key -> digest.update((key + "\n").getBytes(StandardCharsets.UTF_8)));
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
