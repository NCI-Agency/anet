package mil.dds.anet.beans;

import io.leangen.graphql.annotations.GraphQLQuery;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * The consequences of transferring an organization to another tenant (TP-05, TP-07, TP-11, TP-38):
 * what prevents it, which attachments move along, and which attachment links and avatars it
 * removes.
 */
public class OrganizationTransferPreview {

  private final List<String> blockers;
  private final List<AttachmentDetachment> transfers;
  private final List<AttachmentDetachment> detachments;

  public OrganizationTransferPreview(List<String> blockers, List<AttachmentDetachment> transfers,
      List<AttachmentDetachment> detachments) {
    this.blockers = List.copyOf(blockers);
    this.transfers = List.copyOf(transfers);
    this.detachments = List.copyOf(detachments);
  }

  /**
   * @return why the transfer is not possible; empty when it is
   */
  @GraphQLQuery
  public List<String> getBlockers() {
    return blockers;
  }

  /**
   * @return the uses of attachments that move along with the organization, because it (or one of
   *         its positions) is their only user
   */
  @GraphQLQuery
  public List<AttachmentDetachment> getTransfers() {
    return transfers;
  }

  /**
   * @return the attachment links and avatars the transfer removes, because the attachment is also
   *         used elsewhere and stays with its tenant
   */
  @GraphQLQuery
  public List<AttachmentDetachment> getDetachments() {
    return detachments;
  }

  /**
   * @return the value to pass to the transfer to acknowledge exactly these consequences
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
