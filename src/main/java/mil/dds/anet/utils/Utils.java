package mil.dds.anet.utils;

import static mil.dds.anet.AnetApplication.FREEMARKER_VERSION;

import com.google.json.JsonSanitizer;
import freemarker.template.Configuration;
import freemarker.template.DefaultObjectWrapperBuilder;
import io.leangen.graphql.execution.ResolutionEnvironment;
import jakarta.annotation.Nullable;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.ApprovalStep.ApprovalStepType;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.ConfidentialityRecord;
import mil.dds.anet.beans.GenericRelatedObject;
import mil.dds.anet.beans.Location;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.PersonPositionHistory;
import mil.dds.anet.beans.Report;
import mil.dds.anet.beans.SubscribableObject;
import mil.dds.anet.beans.Task;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AnetBaseDao;
import mil.dds.anet.database.ApprovalStepDao;
import mil.dds.anet.database.AttachmentDao;
import mil.dds.anet.database.AuthorizationGroupDao;
import mil.dds.anet.database.EventDao;
import mil.dds.anet.database.EventSeriesDao;
import mil.dds.anet.database.LocationDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.database.TaskDao;
import mil.dds.anet.database.mappers.MapperUtils;
import mil.dds.anet.views.AbstractAnetBean;
import mil.dds.anet.views.AbstractCustomizableAnetBean;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

public class Utils {

  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
  private static final ObjectMapper mapper = MapperUtils.getDefaultMapper();

  private static final int MAX_REPORT_INTENT_LENGTH = 40;
  private static final String EMAIL_ADDRESS_SEPARATOR = ",";

  private static final String DICT_KEY_TYPE = "type";
  private static final String DICT_VALUE_TYPE_SPECIAL_FIELD = "special_field";
  private static final String DICT_VALUE_TYPE_ARRAY_OF_OBJECTS = "array_of_objects";
  private static final String DICT_KEY_OBJECT_FIELDS = "objectFields";
  private static final String DICT_KEY_WIDGET = "widget";
  private static final String DICT_VALUE_WIDGET_RICH_TEXT_EDITOR = "richTextEditor";
  private static final String DICT_KEY_QUESTIONS = "questions";
  private static final String DICT_KEY_QUESTION_SETS = "questionSets";
  private static final String TYPE_RICH_TEXT = "rich_text";

  // For parsing/rewriting ANET links in HTML
  private static final String ANCHOR_TAG = "a";
  private static final String HREF_ATTRIBUTE = "href";
  private static final String ANET_LINK_PREFIX = "urn:anet:";
  private static final String SPAN_TAG = "span";
  private static final String LIST_TAG = "ul";
  private static final String LIST_ITEM_TAG = "li";
  private static final String FROM_PREFIX = "from:";
  private static final String TO_PREFIX = "to:";
  private static final String LINKED_TO_PREFIX = "linked to:";
  private static final String UNLINKED_FROM_PREFIX = "unlinked from:";

  /**
   * Crude method to check whether a uuid is purely integer, in which case it is probably a legacy
   * id; used for backwards-compatibility only.
   *
   * @param uuid the uuid to check
   * @return the integer value of the uuid, or null if it isn't
   */
  public static Integer getInteger(String uuid) {
    try {
      return Integer.parseInt(uuid);
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  public static <T extends AbstractAnetBean> T getByUuid(List<T> list, String uuid) {
    return list.stream().filter(el -> Objects.equals(uuid, el.getUuid())).findFirst().orElse(null);
  }

  /*
   * Performs a diff of the two lists of elements. For each element that is in newElements but is
   * not in oldElements it will call addFunc. For each element that is in oldElements but is not in
   * newElements, it will call removeFunc. For each element that is in both oldElements and
   * newElements, it will call updateFunc (if set).
   */
  public static <T extends AbstractAnetBean> void updateElementsByKey(List<T> oldElements,
      List<T> newElements, Function<T, String> getKey, Consumer<T> addFunc, Consumer<T> removeFunc,
      Consumer<T> updateFunc) {
    final Map<String, T> existingElementsByKey =
        oldElements.stream().collect(Collectors.toMap(getKey, Function.identity()));
    for (final T newElement : newElements) {
      if (existingElementsByKey.remove(getKey.apply(newElement)) != null) {
        // Update existing element (optional)
        if (updateFunc != null) {
          updateFunc.accept(newElement);
        }
      } else {
        // Add this new element (optional)
        if (addFunc != null) {
          addFunc.accept(newElement);
        }
      }
    }

    // Finally remove all items remaining in existingUuids (optional)
    if (removeFunc != null) {
      for (final T oldElement : existingElementsByKey.values()) {
        removeFunc.accept(oldElement);
      }
    }
  }

  public static <T extends AbstractAnetBean> void updateElementsByUuid(List<T> oldElements,
      List<T> newElements, Consumer<T> addFunc, Consumer<T> removeFunc, Consumer<T> updateFunc) {
    updateElementsByKey(oldElements, newElements, T::getUuid, addFunc, removeFunc, updateFunc);
  }

  public static <T extends AbstractAnetBean> void addRemoveElementsByUuid(List<T> oldElements,
      List<T> newElements, Consumer<T> addFunc, Consumer<T> removeFunc) {
    updateElementsByUuid(oldElements, newElements, addFunc, removeFunc, null);
  }

  public static <T> T orIfNull(T value, T ifNull) {
    if (value == null) {
      return ifNull;
    } else {
      return value;
    }
  }

  /**
   * Given a list of organizations and a topParentUuid, this function maps all of the organizations
   * to their highest parent within this list excluding the topParent. This can be used to check for
   * loops.
   */
  public static Map<String, String> buildParentOrgMapping(List<Organization> orgs,
      @Nullable String topParentUuid) {
    // Can't use Collectors.toMap as parent may be null
    final Map<String, String> orgMap = orgs.stream().collect(HashMap::new,
        (m, v) -> m.put(v.getUuid(), v.getParentOrgUuid()), HashMap::putAll);
    return buildParentMapping(orgMap, topParentUuid);
  }

  /**
   * Given a list of tasks and a topParentUuid, this function maps all of the tasks to their highest
   * parent within this list excluding the topParent. This can be used to check for loops.
   */
  public static Map<String, String> buildParentTaskMapping(List<Task> tasks,
      @Nullable String topParentUuid) {
    // Can't use Collectors.toMap as parent may be null
    final Map<String, String> taskMap = tasks.stream().collect(HashMap::new,
        (m, v) -> m.put(v.getUuid(), v.getParentTaskUuid()), HashMap::putAll);
    return buildParentMapping(taskMap, topParentUuid);
  }

  private static Map<String, String> buildParentMapping(Map<String, String> uuidToParentUuidMap,
      @Nullable String topParentUuid) {
    final Map<String, String> result = new HashMap<>();

    for (final Map.Entry<String, String> e : uuidToParentUuidMap.entrySet()) {
      final Set<String> seenUuids = new HashSet<>();
      seenUuids.add(e.getKey());
      final String topLevelParent =
          uuidToParentUuidMap.get(recursivelyDetermineParent(uuidToParentUuidMap, topParentUuid,
              e.getKey(), e.getValue(), seenUuids));
      result.put(e.getKey(), topLevelParent);
    }

    return result;
  }

  private static String recursivelyDetermineParent(Map<String, String> uuidToParentUuidMap,
      @Nullable String topParentUuid, String uuid, String parentUuid, Set<String> seenUuids) {
    if (!Objects.equals(parentUuid, topParentUuid) && uuidToParentUuidMap.containsKey(parentUuid)) {
      if (seenUuids.contains(parentUuid)) {
        final String errorMsg = String
            .format("Loop detected in hierarchy: %1$s is its own (grand…)parent!", parentUuid);
        logger.error(errorMsg);
        throw new IllegalArgumentException(errorMsg);
      }
      seenUuids.add(parentUuid);
      return recursivelyDetermineParent(uuidToParentUuidMap, topParentUuid, parentUuid,
          uuidToParentUuidMap.get(parentUuid), seenUuids);
    }
    return uuid;
  }

  /**
   * Given a list of locations and a topParentUuid, this function maps all of the locations to their
   * highest parent within this list excluding the topParent. This can be used to check for loops.
   */
  public static Map<String, Set<String>> buildParentLocationMapping(List<Location> locations,
      @Nullable String topParentUuid) {
    // Can't use Collectors.toMap as parents may be null
    final Map<String, Set<String>> locationMap =
        locations.stream().collect(HashMap::new, (m, v) -> {
          if (Utils.isEmptyOrNull(v.getParentLocations())) {
            m.put(v.getUuid(), null);
          } else {
            m.put(v.getUuid(),
                v.getParentLocations().stream().map(Location::getUuid).collect(Collectors.toSet()));
          }
        }, HashMap::putAll);
    return buildParentsMapping(locationMap, topParentUuid);
  }

  private static Map<String, Set<String>> buildParentsMapping(
      Map<String, Set<String>> uuidToParentUuidsMap, @Nullable String topParentUuid) {
    final Map<String, Set<String>> result = new HashMap<>();

    for (final Map.Entry<String, Set<String>> e : uuidToParentUuidsMap.entrySet()) {
      final Set<String> seenUuids = new HashSet<>();
      seenUuids.add(e.getKey());
      final Set<String> topLevelParents = recursivelyDetermineParentsFromSet(uuidToParentUuidsMap,
          topParentUuid, e.getKey(), e.getValue(), seenUuids).stream()
          .map(uuidToParentUuidsMap::get).flatMap(Collection::stream).collect(Collectors.toSet());
      result.put(e.getKey(), topLevelParents);
    }

    return result;
  }

  private static Set<String> recursivelyDetermineParentsFromSet(
      Map<String, Set<String>> uuidToParentUuidsMap, @Nullable String topParentUuid, String uuid,
      Set<String> parentUuids, Set<String> seenUuids) {
    if (Utils.isEmptyOrNull(parentUuids)) {
      return Set.of();
    } else {
      return parentUuids.stream()
          .map(parentUuid -> recursivelyDetermineParentsFromUuid(uuidToParentUuidsMap,
              topParentUuid, uuid, parentUuid, seenUuids))
          .flatMap(Collection::stream).collect(Collectors.toSet());
    }
  }

  private static Set<String> recursivelyDetermineParentsFromUuid(
      Map<String, Set<String>> uuidToParentUuidsMap, @Nullable String topParentUuid, String uuid,
      String parentUuid, Set<String> seenUuids) {
    if (!Objects.equals(parentUuid, topParentUuid)
        && uuidToParentUuidsMap.containsKey(parentUuid)) {
      if (seenUuids.contains(parentUuid)) {
        final String errorMsg = String
            .format("Loop detected in hierarchy: %1$s is its own (grand…)parent!", parentUuid);
        logger.error(errorMsg);
        throw new IllegalArgumentException(errorMsg);
      }
      seenUuids.add(parentUuid);
      return recursivelyDetermineParentsFromSet(uuidToParentUuidsMap, topParentUuid, parentUuid,
          uuidToParentUuidsMap.get(parentUuid), seenUuids);
    }
    return Set.of(uuid);
  }

  public static final PolicyFactory HTML_POLICY_DEFINITION = new HtmlPolicyBuilder()
      .allowStandardUrlProtocols()
      // Allow ANET links like "urn:anet:people:uuid"
      .allowUrlProtocols("urn")
      // Allow in-line image data
      .allowUrlProtocols("data").allowAttributes("src").matching(Pattern.compile("^data:image/.*$"))
      .onElements("img")
      // Allow some image attributes
      .allowAttributes("align", "alt", "border", "name", "height", "width", "hspace", "vspace")
      .onElements("img")
      // Allow title="..." on any element.
      .allowAttributes("title").globally()
      // Allow href="..." on <a> elements (but not the 'data:' protocol!).
      .allowAttributes("href").matching(Pattern.compile("^(?!data:).*$")).onElements("a")
      // Defeat link spammers.
      .requireRelNofollowOnLinks()
      // The align attribute on <p> elements can have any value below.
      .allowAttributes("align").matching(true, "center", "left", "right", "justify", "char")
      .onElements("p").allowAttributes("border", "cellpadding", "cellspacing").onElements("table")
      .allowAttributes("colspan", "rowspan").onElements("td", "th").allowStyling()
      // These elements are allowed.
      .allowElements("a", "p", "div", "i", "b", "u", "em", "blockquote", "tt", "strong", "br", "ul",
          "ol", "li", "table", "tr", "td", "thead", "tbody", "th", "span", "h1", "h2", "h3", "h4",
          "h5", "h6", "hr", "img", "strike", "mark")
      .toFactory();

  public static String sanitizeHtml(String input) {
    if (input == null) {
      return null;
    }
    return HTML_POLICY_DEFINITION.sanitize(input);
  }

  public static String sanitizeJson(String dictKey, String inputJson, boolean isAssessment)
      throws JacksonException {
    @SuppressWarnings("unchecked")
    final Map<String, Map<String, Object>> fieldsDefinition =
        (Map<String, Map<String, Object>>) ApplicationContextProvider.getDictionary()
            .getDictionaryEntry(dictKey);
    final Map<String, String> typeDefs =
        extractCustomFieldsTypeDefinitions(fieldsDefinition, isAssessment);
    return sanitizeJson(typeDefs, inputJson);
  }

  public static String sanitizeJson(Map<String, String> typeDefs, String inputJson)
      throws JacksonException {
    if (inputJson == null) {
      // `JsonSanitizer.sanitize(null)` would return `"null"` in this case,
      // but we prefer plain `null`
      return null;
    }
    final String sanitizedJson = JsonSanitizer.sanitize(inputJson);
    final JsonNode jsonTree = mapper.readTree(sanitizedJson);
    internalSanitizeJsonForHtml(typeDefs, null, jsonTree);
    return mapper.writeValueAsString(jsonTree);
  }

  private static Map<String, String> extractCustomFieldsTypeDefinitions(
      Map<String, Map<String, Object>> fieldsDefinition, boolean isAssessment) {
    if (fieldsDefinition == null) {
      return Map.of();
    }
    return isAssessment ? extractAssessmentTypeDefinitions(fieldsDefinition, null)
        : extractCustomFieldsTypeDefinitions(fieldsDefinition, null);
  }

  private static String formatKey(String parentKey, String key) {
    if (parentKey == null) {
      return key;
    }
    return String.format("%s.%s", parentKey, key);
  }

  private static String getType(Map<String, Object> def) {
    final String type = (String) def.get(DICT_KEY_TYPE);
    final String widget = (String) def.get(DICT_KEY_WIDGET);
    if (DICT_VALUE_TYPE_SPECIAL_FIELD.equals(type)
        && DICT_VALUE_WIDGET_RICH_TEXT_EDITOR.equals(widget)) {
      return TYPE_RICH_TEXT;
    } else {
      return type;
    }
  }

  private static Map<String, String> extractCustomFieldsTypeDefinitions(
      Map<String, Map<String, Object>> fieldsDefinition, String parentKey) {
    final Map<String, String> typeDefinitions = new HashMap<>();
    fieldsDefinition.forEach((k, v) -> {
      final String k2 = formatKey(parentKey, k);
      typeDefinitions.put(k2, getType(v));
      if (DICT_VALUE_TYPE_ARRAY_OF_OBJECTS.equals(v.get(DICT_KEY_TYPE))) {
        @SuppressWarnings("unchecked")
        final Map<String, Map<String, Object>> objectFieldsDefinition =
            (Map<String, Map<String, Object>>) v.get(DICT_KEY_OBJECT_FIELDS);
        typeDefinitions.putAll(extractCustomFieldsTypeDefinitions(objectFieldsDefinition, k2));
      }
    });
    return typeDefinitions;
  }

  private static Map<String, String> extractAssessmentTypeDefinitions(
      Map<String, Map<String, Object>> fieldsDefinition, String parentKey) {
    final Map<String, String> typeDefinitions = new HashMap<>();
    final Map<String, Object> questions = fieldsDefinition.get(DICT_KEY_QUESTIONS);
    if (questions != null) {
      questions.forEach((k, v) -> {
        final String key = parentKey == null ? formatKey(parentKey, k)
            : formatKey(formatKey(parentKey, DICT_KEY_QUESTIONS), k);
        @SuppressWarnings("unchecked")
        final Map<String, Object> value = (Map<String, Object>) v;
        typeDefinitions.put(key, getType(value));
        if (DICT_VALUE_TYPE_ARRAY_OF_OBJECTS.equals(value.get(DICT_KEY_TYPE))) {
          @SuppressWarnings("unchecked")
          final Map<String, Map<String, Object>> objectFieldsDefinition =
              (Map<String, Map<String, Object>>) value.get(DICT_KEY_OBJECT_FIELDS);
          typeDefinitions.putAll(extractAssessmentTypeDefinitions(objectFieldsDefinition, key));
        }
      });
    }
    final Map<String, Object> questionSets = fieldsDefinition.get(DICT_KEY_QUESTION_SETS);
    if (questionSets != null) {
      questionSets.forEach((k, v) -> {
        final String key = formatKey(formatKey(parentKey, DICT_KEY_QUESTION_SETS), k);
        @SuppressWarnings("unchecked")
        final Map<String, Map<String, Object>> value = (Map<String, Map<String, Object>>) v;
        typeDefinitions.putAll(extractAssessmentTypeDefinitions(value, key));
      });
    }
    return typeDefinitions;
  }

  private static void internalSanitizeJsonForHtml(Map<String, String> typeDefs, String parentKey,
      JsonNode jsonNode) {
    if (jsonNode.isObject()) {
      final ObjectNode objectNode = (ObjectNode) jsonNode;
      final Iterator<Map.Entry<String, JsonNode>> iterator = objectNode.properties().iterator();
      while (iterator.hasNext()) {
        final Map.Entry<String, JsonNode> entry = iterator.next();
        final String sanitizedKey = sanitizeHtml(entry.getKey());
        if (!entry.getKey().equals(sanitizedKey)) {
          iterator.remove();
        }
        final String k = formatKey(parentKey, sanitizedKey);
        final String typeDef = typeDefs.get(k);
        final JsonNode newValue;
        if (TYPE_RICH_TEXT.equals(typeDef)) {
          newValue = entry.getValue().isNull() ? null
              : objectNode.stringNode(sanitizeHtml(entry.getValue().asString()));
        } else {
          newValue = entry.getValue();
        }
        objectNode.set(sanitizedKey, newValue);
        internalSanitizeJsonForHtml(typeDefs, k, entry.getValue());
      }
    } else if (jsonNode.isArray()) {
      final ArrayNode arrayNode = (ArrayNode) jsonNode;
      for (int i = 0; i < arrayNode.size(); i++) {
        final JsonNode arrayElement = arrayNode.get(i);
        if (arrayElement.isString()) {
          arrayNode.set(i, arrayNode.stringNode(sanitizeHtml(arrayElement.asString())));
        } else {
          internalSanitizeJsonForHtml(typeDefs, parentKey, arrayElement);
        }
      }
    }
  }

  public static JsonNode parseJsonSafe(String dictKey, String inputJson, boolean isAssessment)
      throws JacksonException {
    final String sanitizedJson = Utils.sanitizeJson(dictKey, inputJson, isAssessment);
    return sanitizedJson == null ? null : mapper.readTree(sanitizedJson);
  }

  public static String trimStringReturnNull(String input) {
    if (input == null) {
      return null;
    }
    return input.trim();
  }

  /**
   * Check for empty HTML.
   *
   * @param s string
   * @return true if string renders to 'empty' HTML, i.e. just whitespace
   */
  public static boolean isEmptyHtml(String s) {
    return isEmptyOrNull(trimStringReturnNull(s))
        || isEmptyOrNull(trimStringReturnNull(htmlToText(s)));
  }

  private static String htmlToText(String s) {
    return Jsoup.parse(s).text();
  }

  /**
   * Check for empty or null string.
   *
   * @param s string
   * @return true if string is null or empty
   */
  public static boolean isEmptyOrNull(String s) {
    return s == null || s.isEmpty();
  }

  /**
   * Check for empty or null collection.
   *
   * @param c collection
   * @return true if collection is null or empty
   */
  public static boolean isEmptyOrNull(Collection<?> c) {
    return c == null || c.isEmpty();
  }

  /**
   * Checks whether an email address is allowed according to a list of allowed domains.
   *
   * @param email The email address to check
   * @param allowedDomainNames The list of allowed domain names (wildcards allowed)
   * @return Whether the email is allowed
   */
  public static boolean isEmailAllowed(final String email, final List<String> allowedDomainNames) {
    try {
      return isEmailDomainInList(email, allowedDomainNames);
    } catch (IllegalArgumentException e) {
      logger.error("Failed to process email: {}", email);
      return false;
    }
  }

  /**
   * Checks whether an email address is ignored according to a list of ignored domains.
   *
   * @param email The email address to check
   * @param ignoredDomainNames The list of ignored domain names (wildcards allowed)
   * @return Whether the email is ignored
   */
  public static boolean isEmailIgnored(final String email, final List<String> ignoredDomainNames) {
    try {
      return isEmailDomainInList(email, ignoredDomainNames);
    } catch (IllegalArgumentException e) {
      logger.error("Failed to process email: {}", email);
      return true;
    }
  }

  private static boolean isEmailDomainInList(final String email, final List<String> list)
      throws IllegalArgumentException {
    if (isEmptyOrNull(email) || isEmptyOrNull(list)) {
      return false;
    }

    final String domainSeparator = "@";
    if (!email.contains(domainSeparator)) {
      // Email has no domain
      return false;
    }

    final String[] splittedEmail = email.trim().split(domainSeparator);
    if (splittedEmail.length != 2) {
      // Email is expected to have two parts: username@domain
      throw new IllegalArgumentException("Malformed email: " + email);
    }

    // Find the domain name
    final String domainName = splittedEmail[1].toLowerCase();

    // Compile a list of regex patterns we want to use to filter and then find any match
    final String wildcard = "*";
    return list.stream().map(domain -> domainToRegexPattern(domain, wildcard))
        .anyMatch(domainPattern -> domainPattern.matcher(domainName).matches());
  }

  private static Pattern domainToRegexPattern(final String domain, final String wildcard) {
    final String regex = domain.replace(".", "[.]") // replace dots
        .replace(wildcard, ".*?"); // replace wildcards
    return Pattern.compile("^" + regex + "$");
  }

  /**
   * Replaces a tenant's approval workflows on an organization, objective or location; a workflow
   * given as null is left as it is. Workflows of other tenants on the same record are not touched
   * (TP-16).
   */
  public static void updateApprovalSteps(String relatedObjectUuid, String tenantUuid,
      List<ApprovalStep> planningApprovalSteps, List<ApprovalStep> approvalSteps) {
    updateWorkflow(relatedObjectUuid, tenantUuid, ApprovalStepType.PLANNING_APPROVAL,
        planningApprovalSteps);
    updateWorkflow(relatedObjectUuid, tenantUuid, ApprovalStepType.REPORT_APPROVAL, approvalSteps);
  }

  private static void updateWorkflow(String relatedObjectUuid, String tenantUuid,
      ApprovalStepType type, List<ApprovalStep> steps) {
    if (steps == null) {
      return;
    }
    logger.debug("Editing {} steps of tenant {} for {}", type, tenantUuid, relatedObjectUuid);
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    final ApprovalStepDao approvalStepDao = engine.getApprovalStepDao();
    final List<ApprovalStep> existingSteps = approvalStepDao
        .getWorkflow(engine.getContext(), type, relatedObjectUuid, tenantUuid).join();
    for (final ApprovalStep step : steps) {
      Utils.validateApprovalStep(step);
      step.setType(type);
      step.setRelatedObjectUuid(relatedObjectUuid);
      step.setOwnerTenantUuid(tenantUuid);
    }

    Utils.addRemoveElementsByUuid(existingSteps, steps, approvalStepDao::insert,
        oldStep -> approvalStepDao.delete(DaoUtils.getUuid(oldStep)));

    Utils.updateSteps(steps, existingSteps);
  }

  /**
   * TP-40: moves the approval workflows of other tenants on a record that disappears in a merge to
   * the surviving record, and records that in the history of each of those tenants.
   */
  public static void moveWorkflowsOfOtherTenants(Person user, String tableName, String loserUuid,
      AbstractAnetBean winner, String recordTenantUuid) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    engine.getApprovalStepDao()
        .moveWorkflowsOfOtherTenants(loserUuid, winner.getUuid(), recordTenantUuid)
        .forEach(tenantUuid -> engine.getAuditTrailDao().logUpdateForTenant(user, tenantUuid,
            tableName, winner, "approval rules have moved here because of a merge",
            Utils.getElementDetails("merged record: ", tableName, loserUuid)));
  }

  // Helper method that diffs the name/members of an approvalStep
  private static void updateStep(ApprovalStep newStep, ApprovalStep oldStep) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    final ApprovalStepDao approvalStepDao = engine.getApprovalStepDao();
    newStep.setUuid(oldStep.getUuid()); // Always want to make changes to the existing step
    approvalStepDao.update(newStep);

    if (newStep.getApprovers() != null) {
      Utils.addRemoveElementsByUuid(oldStep.loadApprovers(engine.getContext()).join(),
          newStep.getApprovers(),
          newPosition -> approvalStepDao.addApprover(newStep, DaoUtils.getUuid(newPosition)),
          oldPosition -> approvalStepDao.removeApprover(newStep, DaoUtils.getUuid(oldPosition)));
    }
  }

  // Helper method that updates a list of approval steps
  private static void updateSteps(List<ApprovalStep> steps, List<ApprovalStep> existingSteps) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    final ApprovalStepDao approvalStepDao = engine.getApprovalStepDao();
    for (int i = 0; i < steps.size(); i++) {
      ApprovalStep curr = steps.get(i);
      ApprovalStep next = (i == (steps.size() - 1)) ? null : steps.get(i + 1);
      curr.setNextStepUuid(DaoUtils.getUuid(next));
      ApprovalStep existingStep = Utils.getByUuid(existingSteps, curr.getUuid());
      // If this step didn't exist before, we still need to set the nextStepUuid on it, but
      // don't need to do a deep update.
      if (existingStep == null) {
        approvalStepDao.update(curr);
      } else {
        // Check for updates to name, nextStepUuid and approvers.
        Utils.updateStep(curr, existingStep);
      }
    }
  }

  public static void validateApprovalStep(ApprovalStep step) {
    if (Utils.isEmptyOrNull(step.getName())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "A name is required for every approval step");
    }
    if (Utils.isEmptyOrNull(step.getApprovers())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "An approver is required for every approval step");
    }
  }

  public static Configuration getFreemarkerConfig(Class<?> clazz) {
    final Configuration freemarkerConfig = new Configuration(FREEMARKER_VERSION);
    // auto-escape HTML in our .ftlh templates
    freemarkerConfig.setRecognizeStandardFileExtensions(true);
    freemarkerConfig.setObjectWrapper(new DefaultObjectWrapperBuilder(FREEMARKER_VERSION).build());
    freemarkerConfig.loadBuiltInEncodingMap();
    freemarkerConfig.setDefaultEncoding(StandardCharsets.UTF_8.name());
    freemarkerConfig.setClassForTemplateLoading(clazz, "/");
    freemarkerConfig.setAPIBuiltinEnabled(true);
    return freemarkerConfig;
  }

  public static Set<String> getSubFields(ResolutionEnvironment env) {
    return env.dataFetchingEnvironment.getSelectionSet().getFields().stream()
        .map(sf -> sf.getQualifiedName()).collect(Collectors.toSet());
  }

  public static String getEmailNetworkForNotifications() {
    return (String) ApplicationContextProvider.getDictionary()
        .getDictionaryEntry("emailNetworkForNotifications");
  }

  private static Locale getLocaleForDateFormatters(AnetDictionary dict) {
    // For ISO 8601, Monday is the first day of the week, else it is Sunday
    final var useISO8601 = Boolean.TRUE.equals(dict.getDictionaryEntry("useISO8601"));
    // Pretty ugly, as it always assumes English, but at least we can control the first day of the
    // week (and the first week of the year) this way…
    return Locale.of("en", useISO8601 ? "GB" : "US");
  }

  public static DateTimeFormatter getDateFormatter(AnetDictionary dict, String key) {
    return DateTimeFormatter.ofPattern((String) dict.getDictionaryEntry(key))
        .withLocale(getLocaleForDateFormatters(dict)).withZone(DaoUtils.getServerLocalZoneId());
  }

  public static DateTimeFormatter getDateTimeFormatter(AnetDictionary dict, String key) {
    return DateTimeFormatter.ofPattern((String) dict.getDictionaryEntry(key))
        .withLocale(getLocaleForDateFormatters(dict)).withZone(DaoUtils.getServerLocalZoneId());
  }

  public static DateTimeFormatter getEngagementDateFormatter(AnetDictionary dict,
      boolean includeTime, String dateTimeKey, String dateKey) {
    final String pattern = (String) dict.getDictionaryEntry(includeTime ? dateTimeKey : dateKey);
    return DateTimeFormatter.ofPattern(pattern).withLocale(getLocaleForDateFormatters(dict))
        .withZone(DaoUtils.getServerLocalZoneId());
  }

  public static String getReportLabel(AnetDictionary dict, Report r) {
    return Utils.ellipsizeOnWords(r.getIntent(),
        Utils.orIfNull((Integer) dict.getDictionaryEntry("fields.report.intent.maxLength"),
            MAX_REPORT_INTENT_LENGTH));
  }

  public static String ellipsizeOnWords(String value, int maxLength) {
    if (isEmptyOrNull(value)) {
      return value;
    }

    final String space = " ";
    final String singleSpacedValue = value.replaceAll("\\s+", space).trim();

    if (singleSpacedValue.length() <= maxLength) {
      return singleSpacedValue;
    }

    String trimmedStr = singleSpacedValue.substring(0, maxLength);
    final int lastSpace = trimmedStr.lastIndexOf(space);
    if (lastSpace != -1) {
      trimmedStr = trimmedStr.substring(0, lastSpace);
    }

    return trimmedStr + "…";
  }

  public static Element getTextDetails(String details) {
    return new Element(SPAN_TAG).text(details);
  }

  public static Element getFromToDetails(String oldRelatedObjectType, String oldRelatedObjectUuid,
      String newRelatedObjectType, String newRelatedObjectUuid) {
    return getElementDetails(FROM_PREFIX, oldRelatedObjectType, oldRelatedObjectUuid)
        .appendChild(getElementDetails(TO_PREFIX, newRelatedObjectType, newRelatedObjectUuid));
  }

  public static Element getLinkedToDetails(String relatedObjectType, String relatedObjectUuid) {
    return getElementDetails(LINKED_TO_PREFIX, relatedObjectType, relatedObjectUuid);
  }

  public static Element getLinkedToDetails(List<GenericRelatedObject> relatedObjects) {
    return getElementListDetails(LINKED_TO_PREFIX, relatedObjects);
  }

  public static Element getUnlinkedFromDetails(String relatedObjectType, String relatedObjectUuid) {
    return getElementDetails(UNLINKED_FROM_PREFIX, relatedObjectType, relatedObjectUuid);
  }

  public static Element getUnlinkedFromDetails(List<GenericRelatedObject> relatedObjects) {
    return getElementListDetails(UNLINKED_FROM_PREFIX, relatedObjects);
  }

  public static Element getEntityUrn(String relatedObjectType, String relatedObjectUuid) {
    final DaoEntityNameTuple daoEntityNameTuple = getDaoEntityNameTuple(relatedObjectType);
    return new Element(ANCHOR_TAG)
        .attr(HREF_ATTRIBUTE,
            String.format("%1$s%2$s:%3$s", ANET_LINK_PREFIX, relatedObjectType, relatedObjectUuid))
        .appendChild(new TextNode(
            String.format("%1$s:%2$s", daoEntityNameTuple.entityName(), relatedObjectUuid)));
  }

  public static Element getElementDetails(String prefix, String relatedObjectType,
      String relatedObjectUuid) {
    return new Element(SPAN_TAG).text(prefix)
        .appendChild(getEntityUrn(relatedObjectType, relatedObjectUuid));
  }

  public static Element getElementListDetails(String prefix,
      List<GenericRelatedObject> relatedObjects) {
    final Element element = new Element(SPAN_TAG);
    if (Utils.isEmptyOrNull(relatedObjects)) {
      element.text(prefix + " - ");
    } else {
      final Element list = new Element(LIST_TAG);
      relatedObjects.forEach(ro -> list.appendChild(new Element(LIST_ITEM_TAG)
          .appendChild(getEntityUrn(ro.getRelatedObjectType(), ro.getRelatedObjectUuid()))));
      element.text(prefix).appendChild(list);
    }
    return element;
  }

  public static Element getFromToDetails(String relatedObjectType,
      List<? extends AbstractAnetBean> oldRelatedObjects,
      List<? extends AbstractAnetBean> newRelatedObjects) {
    return getElementListDetails(FROM_PREFIX, relatedObjectType, oldRelatedObjects)
        .appendChild(getElementListDetails(TO_PREFIX, relatedObjectType, newRelatedObjects));
  }

  public static Element getUnlinkedFromDetails(String prefix, String relatedObjectType,
      List<? extends AbstractAnetBean> relatedObjects) {
    return getElementListDetails(prefix, relatedObjectType, relatedObjects);
  }

  public static Element getElementListDetails(String prefix, String relatedObjectType,
      List<? extends AbstractAnetBean> relatedObjects) {
    final Element element = new Element(SPAN_TAG);
    if (Utils.isEmptyOrNull(relatedObjects)) {
      element.text(prefix + " - ");
    } else {
      final Element list = new Element(LIST_TAG);
      relatedObjects.forEach(ro -> list.appendChild(
          new Element(LIST_ITEM_TAG).appendChild(getEntityUrn(relatedObjectType, ro.getUuid()))));
      element.text(prefix).appendChild(list);
    }
    return element;
  }

  public static Element getPreviousPositionsDetails(
      List<PersonPositionHistory> oldPreviousPositions,
      List<PersonPositionHistory> newPreviousPositions, boolean forPerson) {
    return getPreviousPositionsDetails(FROM_PREFIX, oldPreviousPositions, forPerson)
        .appendChild(getPreviousPositionsDetails(TO_PREFIX, newPreviousPositions, forPerson));
  }

  private static Element getPreviousPositionsDetails(String prefix,
      List<PersonPositionHistory> previousPositions, boolean forPerson) {
    final Element element = new Element(SPAN_TAG);
    if (Utils.isEmptyOrNull(previousPositions)) {
      element.text(prefix + " - ");
    } else {
      final Element list = new Element(LIST_TAG);
      previousPositions.forEach(pp -> list.appendChild(new Element(LIST_ITEM_TAG)
          .appendChild(getEntityUrn(forPerson ? PositionDao.TABLE_NAME : PersonDao.TABLE_NAME,
              forPerson ? pp.getPositionUuid() : pp.getPersonUuid()))
          .appendChild(new TextNode(String.format(", %s, start time: %s, end time: %s",
              Boolean.TRUE.equals(pp.getPrimary()) ? "primary" : "additional",
              formatDateTime(pp.getStartTime()), formatDateTime(pp.getEndTime()))))));
      element.text(prefix).appendChild(list);
    }
    return element;
  }

  private static String formatDateTime(Instant instant) {
    final DateTimeFormatter dateTimeFormatter = getDateTimeFormatter(
        ApplicationContextProvider.getDictionary(), "dateFormats.email.withTime");
    return instant == null ? "-" : dateTimeFormatter.format(instant);
  }

  public static List<Attachment> getAttachments(AbstractCustomizableAnetBean entity,
      String richText) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    final List<Attachment> directAttachments = entity.loadAttachments(engine.getContext()).join();
    final Set<String> directAttachmentUuids =
        directAttachments.stream().map(Attachment::getUuid).collect(Collectors.toSet());
    final Set<String> richTextAttachmentUuids = Utils.getAttachmentUuids(richText);
    richTextAttachmentUuids.removeAll(directAttachmentUuids);
    final List<Attachment> richTextAttachments =
        engine.getAttachmentDao().getByIds(new ArrayList<>(richTextAttachmentUuids));
    return Stream
        .concat(directAttachments.stream(), richTextAttachments.stream().filter(Objects::nonNull))
        .toList();
  }

  private static Set<String> getAttachmentUuids(String htmlString) {
    final Set<String> attachmentUuids = new HashSet<>();
    if (!Utils.isEmptyOrNull(htmlString)) {
      final Document reportDoc = Jsoup.parse(htmlString);
      final Elements anchors = reportDoc.getElementsByTag(ANCHOR_TAG);
      anchors.forEach(anchor -> {
        final Elements anetLinks =
            anchor.getElementsByAttributeValueStarting(HREF_ATTRIBUTE, ANET_LINK_PREFIX);
        anetLinks.forEach(anetLink -> {
          final TypeUuidTuple typeUuidTuple = getTypeUuidTuple(anetLink);
          if (AttachmentDao.TABLE_NAME.equals(typeUuidTuple.type())) {
            attachmentUuids.add(typeUuidTuple.uuid());
          }
        });
      });
    }
    return attachmentUuids;
  }

  public static String replaceAnetLinks(String htmlString, boolean useCids) {
    final AnetDictionary dict = ApplicationContextProvider.getDictionary();
    final String anetServerUrl = ApplicationContextProvider.getConfig().getServerUrl();
    final Document reportDoc = Jsoup.parse(htmlString);
    final Elements anchors = reportDoc.getElementsByTag(ANCHOR_TAG);
    anchors.forEach(anchor -> {
      final Elements anetLinks =
          anchor.getElementsByAttributeValueStarting(HREF_ATTRIBUTE, ANET_LINK_PREFIX);
      anetLinks.forEach(anetLink -> {
        final TypeUuidTuple tut = getTypeUuidTuple(anetLink);
        final DaoEntityNameTuple daoEntityNameTuple = getDaoEntityNameTuple(tut.type());
        if (daoEntityNameTuple.dao() != null) {
          replaceHref(anetLink, anetServerUrl, tut);
          replaceInnerHtml(anetLink, dict, anetServerUrl, useCids, daoEntityNameTuple, tut.uuid());
        }
      });
    });
    return reportDoc.body().html();
  }

  public static List<String> splitEmailAddresses(String emailAddresses) {
    final List<String> l = isEmptyOrNull(emailAddresses) ? null
        : Arrays.stream(emailAddresses.split(EMAIL_ADDRESS_SEPARATOR))
            .filter(ea -> !isEmptyOrNull(ea)).toList();
    return isEmptyOrNull(l) ? null : l;
  }

  public static String joinEmailAddresses(List<String> emailAddresses) {
    final String s = isEmptyOrNull(emailAddresses) ? null
        : emailAddresses.stream().filter(ea -> !isEmptyOrNull(ea))
            .collect(Collectors.joining(EMAIL_ADDRESS_SEPARATOR));
    return isEmptyOrNull(s) ? null : s;
  }

  private record TypeUuidTuple(String type, String uuid) {
  }

  private static TypeUuidTuple getTypeUuidTuple(String[] linkParts) {
    final String tableName = linkParts.length > 0 ? linkParts[0] : "";
    final String objectUuid = linkParts.length > 1 ? linkParts[1] : "";
    return new TypeUuidTuple(tableName, objectUuid);
  }

  private static void replaceHref(Element anetLink, String anetServerUrl, TypeUuidTuple tut) {
    anetLink.attr(HREF_ATTRIBUTE, String.format("%s/%s/%s", anetServerUrl, tut.type(), tut.uuid()));
  }

  private static TypeUuidTuple getTypeUuidTuple(Element anetLink) {
    final Attribute href = anetLink.attribute(HREF_ATTRIBUTE);
    return getTypeUuidTuple(
        Objects.requireNonNull(href).getValue().replace(ANET_LINK_PREFIX, "").split(":", 2));
  }

  private static void replaceInnerHtml(Element anetLink, AnetDictionary dict, String anetServerUrl,
      boolean useCids, DaoEntityNameTuple daoEntityNameTuple, String uuid) {
    anetLink.empty();
    anetLink.appendChildren(getInnerNodes(daoEntityNameTuple.dao(), dict, anetServerUrl, useCids,
        daoEntityNameTuple.entityName(), uuid));
  }

  private record DaoEntityNameTuple(AnetBaseDao<? extends AbstractAnetBean, ?> dao,
      String entityName) {
  }

  private static DaoEntityNameTuple getDaoEntityNameTuple(String tableName) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    return switch (tableName) {
      case AttachmentDao.TABLE_NAME ->
        new DaoEntityNameTuple(engine.getAttachmentDao(), "Attachment");
      // Match both the old and the new URL
      case AuthorizationGroupDao.TABLE_NAME, "communities" ->
        new DaoEntityNameTuple(engine.getAuthorizationGroupDao(), "AuthorizationGroup");
      case EventDao.TABLE_NAME -> new DaoEntityNameTuple(engine.getEventDao(), "Event");
      case EventSeriesDao.TABLE_NAME ->
        new DaoEntityNameTuple(engine.getEventSeriesDao(), "EventSeries");
      case LocationDao.TABLE_NAME -> new DaoEntityNameTuple(engine.getLocationDao(), "Location");
      case OrganizationDao.TABLE_NAME ->
        new DaoEntityNameTuple(engine.getOrganizationDao(), "Organization");
      case PersonDao.TABLE_NAME -> new DaoEntityNameTuple(engine.getPersonDao(), "Person");
      case PositionDao.TABLE_NAME -> new DaoEntityNameTuple(engine.getPositionDao(), "Position");
      case ReportDao.TABLE_NAME -> new DaoEntityNameTuple(engine.getReportDao(), "Report");
      case TaskDao.TABLE_NAME -> new DaoEntityNameTuple(engine.getTaskDao(), "Task");
      default -> new DaoEntityNameTuple(null, tableName);
    };
  }

  private static Collection<? extends Node> getInnerNodes(
      AnetBaseDao<? extends AbstractAnetBean, ?> dao, AnetDictionary dict, String anetServerUrl,
      boolean useCids, String objectType, String objectUuid) {
    final AbstractAnetBean obj =
        dao instanceof ReportDao reportDao ? reportDao.getByUuid(objectUuid, null)
            : dao.getByUuid(objectUuid);
    switch (obj) {
      case SubscribableObject subscribableObject -> {
        return List.of(new TextNode(subscribableObject.getObjectLabel()));
      }
      case Attachment attachment -> {
        final var classification = getAttachmentConfidentialityLabel(dict, attachment);
        final String label = attachment.getObjectLabel();
        if (isImage(attachment) && hasContent(attachment)) {
          final Element innerNode =
              new Element(SPAN_TAG).classNames(Set.of("rich-text-image-wrapper"));
          innerNode.appendChild(new Element(SPAN_TAG)
              .classNames(Set.of("rich-text-image-classification")).text(classification));
          innerNode.appendChild(new Element("img").classNames(Set.of("rich-text-image"))
              .attr("src", getAttachmentUrl(anetServerUrl, useCids, objectUuid))
              .attr("alt", label));
          innerNode.appendChild(
              new Element(SPAN_TAG).classNames(Set.of("rich-text-image-caption")).text(label));
          return List.of(innerNode);
        } else {
          final Element innerNode1 = new Element(SPAN_TAG).classNames(Set.of("attachment-icon"))
              .text(getAttachmentIcon(attachment));
          final Element innerNode2 = new Element(SPAN_TAG)
              .classNames(Set.of("d-inline-flex", "flex-column", "align-middle"));
          innerNode2.appendChild(new Element(SPAN_TAG)
              .classNames(Set.of("attachment-classification")).text(classification));
          innerNode2.appendChild(
              new Element(SPAN_TAG).classNames(Set.of("attachment-caption")).text(label));
          return List.of(innerNode1, innerNode2);
        }
      }
      case null -> {
        return List
            .of(new TextNode("[%s with uuid %s not found]".formatted(objectType, objectUuid)));
      }
      default -> {
        return List.of(new TextNode("entity %s::%s".formatted(objectType, objectUuid)));
      }
    }
  }

  public static String getAttachmentUrl(String anetServerUrl, boolean useCids, String objectUuid) {
    return useCids ? String.format("cid:%s", objectUuid)
        : String.format("%1$s/api/attachment/view/%2$s", anetServerUrl, objectUuid);
  }

  public static String getAttachmentConfidentialityLabel(AnetDictionary dict,
      Attachment attachment) {
    final var attachmentClassification = ConfidentialityRecord
        .getConfidentialityLabelForChoice(dict, attachment.getClassification());
    return attachmentClassification == null ? ""
        : String.format("[%s]", ConfidentialityRecord.create(attachmentClassification));
  }

  private static boolean hasMimeType(Attachment attachment) {
    return attachment != null && attachment.getMimeType() != null;
  }

  public static boolean isPdf(Attachment attachment) {
    return hasMimeType(attachment) && attachment.getMimeType().equals("application/pdf");
  }

  public static boolean isText(Attachment attachment) {
    return hasMimeType(attachment) && attachment.getMimeType().startsWith("text/");
  }

  public static boolean isVideo(Attachment attachment) {
    return hasMimeType(attachment) && attachment.getMimeType().startsWith("video/");
  }

  public static boolean isImage(Attachment attachment) {
    return hasMimeType(attachment) && attachment.getMimeType().startsWith("image/");
  }

  public static boolean hasContent(Attachment attachment) {
    return attachment.getContentLength() != null && attachment.getContentLength() >= 0;
  }

  public static String getAttachmentIcon(Attachment attachment) {
    final String icon;
    if (!hasContent(attachment)) {
      icon = "\uD83D\uDEAB"; // 🚫
    } else if (isPdf(attachment)) {
      icon = "\uD83D\uDCD1"; // 🖺 📑
    } else if (isText(attachment)) {
      icon = "\uD83D\uDCC4"; // 🖹 📄
    } else if (isVideo(attachment)) {
      icon = "\uD83C\uDFA5"; // 🎥
    } else {
      icon = "\uD83D\uDD22"; // 🯄 🔢
    }
    return icon;
  }

  public static StreamingResponseBody toYamlStream(Map<String, Object> data) {
    final DumperOptions options = new DumperOptions();
    options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
    options.setIndent(2);
    options.setIndicatorIndent(2);
    options.setIndentWithIndicator(true);

    final Yaml yaml = new Yaml(options);

    return outputStream -> {
      try (Writer writer = new OutputStreamWriter(outputStream, StandardCharsets.UTF_8)) {
        yaml.dump(data, writer);
      }
    };
  }

}
