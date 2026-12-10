package mil.dds.anet.beans;

import com.fasterxml.jackson.annotation.JsonIgnore;
import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLInputField;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.utils.IdDataLoaderKey;
import mil.dds.anet.views.AbstractAnetBean;
import mil.dds.anet.views.UuidFetcher;

public class Attachment extends AbstractAnetBean implements WithOwnerTenant, RelatableObject {

  @GraphQLQuery
  @GraphQLInputField
  private String mimeType;

  @GraphQLQuery
  @GraphQLInputField
  private Long contentLength;

  @GraphQLQuery
  @GraphQLInputField
  private String fileName;

  @GraphQLQuery
  @GraphQLInputField
  private String description;

  @GraphQLQuery
  @GraphQLInputField
  private String classification;

  @GraphQLQuery
  @GraphQLInputField
  private String caption;

  // TP-20: a public attachment is visible to all tenants
  @GraphQLQuery
  @GraphQLInputField
  private Boolean isPublic;

  // annotated below
  private ForeignObjectHolder<Person> author = new ForeignObjectHolder<>();

  // annotated below
  private List<GenericRelatedObject> attachmentRelatedObjects;
  // annotated below; non-GraphQL input, assigned by the server
  private ForeignObjectHolder<Tenant> ownerTenant = new ForeignObjectHolder<>();

  public String getMimeType() {
    return mimeType;
  }

  public void setMimeType(String mimeType) {
    this.mimeType = mimeType;
  }

  public Long getContentLength() {
    return contentLength;
  }

  public void setContentLength(Long contentLength) {
    this.contentLength = contentLength;
  }

  public String getFileName() {
    return fileName;
  }

  public void setFileName(String fileName) {
    this.fileName = fileName;
  }

  public String getDescription() {
    return description;
  }

  public void setDescription(String description) {
    this.description = description;
  }

  public void setClassification(String classification) {
    this.classification = classification;
  }

  public String getClassification() {
    return classification;
  }

  @GraphQLQuery(name = "author")
  public CompletableFuture<Person> loadAuthor(@GraphQLRootContext GraphQLContext context) {
    if (author.hasForeignObject()) {
      return CompletableFuture.completedFuture(author.getForeignObject());
    }
    return new UuidFetcher<Person>().load(context, IdDataLoaderKey.PEOPLE, author.getForeignUuid())
        .thenApply(o -> {
          author.setForeignObject(o);
          return o;
        });
  }

  @JsonIgnore
  public void setAuthorUuid(String authorUuid) {
    this.author = new ForeignObjectHolder<>(authorUuid);
  }

  @JsonIgnore
  public String getAuthorUuid() {
    return author.getForeignUuid();
  }

  @GraphQLInputField(name = "author")
  public void setAuthor(Person author) {
    this.author = new ForeignObjectHolder<>(author);
  }

  public Person getAuthor() {
    return author.getForeignObject();
  }

  public String getCaption() {
    return caption;
  }

  public void setCaption(String caption) {
    this.caption = caption;
  }

  public Boolean getIsPublic() {
    return isPublic;
  }

  public void setIsPublic(Boolean isPublic) {
    this.isPublic = isPublic;
  }

  @GraphQLQuery(name = "attachmentRelatedObjects")
  public CompletableFuture<List<GenericRelatedObject>> loadAttachmentRelatedObjects(
      @GraphQLRootContext GraphQLContext context) {
    if (attachmentRelatedObjects != null) {
      return CompletableFuture.completedFuture(attachmentRelatedObjects);
    }
    return engine().getAttachmentDao().getRelatedObjects(context, this).thenApply(o -> {
      attachmentRelatedObjects = o;
      return o;
    });
  }

  public List<GenericRelatedObject> getAttachmentRelatedObjects() {
    return attachmentRelatedObjects;
  }

  @GraphQLInputField(name = "attachmentRelatedObjects")
  public void setAttachmentRelatedObjects(List<GenericRelatedObject> attachmentRelatedObjects) {
    this.attachmentRelatedObjects = attachmentRelatedObjects;
  }

  @Override
  @GraphQLQuery(name = "ownerTenant")
  public CompletableFuture<Tenant> loadOwnerTenant(@GraphQLRootContext GraphQLContext context) {
    return WithOwnerTenant.load(context, ownerTenant);
  }

  @Override
  @JsonIgnore
  public void setOwnerTenantUuid(String ownerTenantUuid) {
    this.ownerTenant = new ForeignObjectHolder<>(ownerTenantUuid);
  }

  @Override
  @JsonIgnore
  public String getOwnerTenantUuid() {
    return ownerTenant.getForeignUuid();
  }

  @JsonIgnore
  public Tenant getOwnerTenant() {
    return ownerTenant.getForeignObject();
  }

  @Override
  public String toString() {
    return String.format("[uuid:%s, file name:%s, mime type:%s]", uuid, getFileName(),
        getMimeType());
  }

  public String getObjectLabel() {
    return Objects.requireNonNullElse(this.getCaption(), this.getFileName());
  }

}
