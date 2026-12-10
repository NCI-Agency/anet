package mil.dds.anet.beans;

import io.leangen.graphql.annotations.GraphQLQuery;

/**
 * TP-11: a link between an attachment and a record (or the record's avatar) that an ownership
 * change would make incompatible, and that is therefore removed with it.
 */
public class AttachmentDetachment {

  private final String attachmentUuid;
  private final String attachmentCaption;
  private final String relatedObjectType;
  private final String relatedObjectUuid;
  private final boolean avatar;

  public AttachmentDetachment(String attachmentUuid, String attachmentCaption,
      String relatedObjectType, String relatedObjectUuid, boolean avatar) {
    this.attachmentUuid = attachmentUuid;
    this.attachmentCaption = attachmentCaption;
    this.relatedObjectType = relatedObjectType;
    this.relatedObjectUuid = relatedObjectUuid;
    this.avatar = avatar;
  }

  @GraphQLQuery
  public String getAttachmentUuid() {
    return attachmentUuid;
  }

  @GraphQLQuery
  public String getAttachmentCaption() {
    return attachmentCaption;
  }

  @GraphQLQuery
  public String getRelatedObjectType() {
    return relatedObjectType;
  }

  @GraphQLQuery
  public String getRelatedObjectUuid() {
    return relatedObjectUuid;
  }

  /**
   * @return whether the attachment is the record's avatar (otherwise it is a usage link)
   */
  @GraphQLQuery
  public boolean isAvatar() {
    return avatar;
  }

  /**
   * @return a stable description of this detachment, for the acknowledgement
   */
  public String getKey() {
    return String.join(":", avatar ? "avatar" : "link", relatedObjectType, relatedObjectUuid,
        attachmentUuid);
  }
}
