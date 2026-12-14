package mil.dds.anet.utils;

import java.util.List;
import mil.dds.anet.config.ApplicationContextProvider;

/**
 * The personal data in the tenant profile of a person, for which a tenant can have its own
 * authorized communities (TP-52).
 */
public enum PersonalData {
  BIOGRAPHY("biography"), PHONE_NUMBER("phoneNumber"), EMAIL_ADDRESSES("emailAddresses");

  private final String fieldName;

  PersonalData(String fieldName) {
    this.fieldName = fieldName;
  }

  public String getFieldName() {
    return fieldName;
  }

  /**
   * @return the communities that may see this data in a tenant profile, or null when everybody in
   *         the tenant may
   */
  @SuppressWarnings("unchecked")
  public List<String> getAuthorizationGroupUuids() {
    return (List<String>) ApplicationContextProvider.getDictionary()
        .getDictionaryEntry(String.format("fields.person.%1$s.authorizationGroupUuids", fieldName));
  }
}
