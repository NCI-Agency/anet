package mil.dds.anet.emails;

import freemarker.template.Configuration;
import freemarker.template.DefaultObjectWrapper;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import graphql.GraphQLContext;
import java.io.IOException;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;
import mil.dds.anet.beans.ConfidentialityRecord;
import mil.dds.anet.config.AnetConfig;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.utils.Utils;

/**
 * Builds the template context for, and renders, the HTML of an {@link AnetEmailAction}. Shared by
 * the email worker and the report PDF export, so both produce the same output.
 */
public final class EmailTemplateRenderer {

  private EmailTemplateRenderer() {}

  /**
   * Builds the template context for an email action.
   *
   * @return the template context, or {@code null} when the action has nothing to send
   */
  public static Map<String, Object> buildTemplateContext(AnetConfig config, AnetDictionary dict,
      GraphQLContext context, AnetEmailAction action) {
    final Map<String, Object> emailContext = new HashMap<>();
    emailContext.put("context", context);
    emailContext.put("serverUrl", config.getServerUrl());
    final var siteClassification = ConfidentialityRecord.getConfidentialityLabelForChoice(dict,
        (String) dict.getDictionaryEntry("siteClassification"));
    emailContext.put("SECURITY_BANNER_CLASSIFICATION",
        ConfidentialityRecord.create(siteClassification).toString());
    emailContext.put("SECURITY_BANNER_COLOR", siteClassification.get("color"));
    emailContext.put("SUPPORT_EMAIL_ADDR", dict.getDictionaryEntry("SUPPORT_EMAIL_ADDR"));
    emailContext.put("dateFormatter", Utils.getDateFormatter(dict, "dateFormats.email.date"));
    emailContext.put("dateTimeFormatter",
        Utils.getDateTimeFormatter(dict, "dateFormats.email.withTime"));
    final boolean engagementsIncludeTimeAndDuration =
        Boolean.TRUE.equals(dict.getDictionaryEntry("engagementsIncludeTimeAndDuration"));
    emailContext.put("engagementsIncludeTimeAndDuration", engagementsIncludeTimeAndDuration);
    emailContext.put("engagementDateFormatter", Utils.getEngagementDateFormatter(dict,
        engagementsIncludeTimeAndDuration, "dateFormats.email.withTime", "dateFormats.email.date"));
    @SuppressWarnings("unchecked")
    final Map<String, Object> fields = (Map<String, Object>) dict.getDictionaryEntry("fields");
    emailContext.put("fields", fields);
    emailContext.put("dict", dict);

    return action.buildContext(emailContext);
  }

  /**
   * Processes the action's template into HTML for a PDF rendition of the email: the same template
   * and context, with {@code forPdf} set so a template can add print-only parts.
   */
  public static String renderPdfHtml(AnetEmailAction action, Map<String, Object> emailContext)
      throws IOException, TemplateException {
    final Map<String, Object> pdfContext = new HashMap<>(emailContext);
    pdfContext.put("forPdf", true);
    return renderHtml(action, pdfContext);
  }

  /** Processes the action's template with the given context into HTML. */
  public static String renderHtml(AnetEmailAction action, Map<String, Object> emailContext)
      throws IOException, TemplateException {
    final StringWriter writer = new StringWriter();
    final Configuration freemarkerConfig = Utils.getFreemarkerConfig(EmailTemplateRenderer.class);
    final Template temp = freemarkerConfig.getTemplate(action.getTemplateName());
    emailContext.put("statics",
        ((DefaultObjectWrapper) freemarkerConfig.getObjectWrapper()).getStaticModels());
    // scan:ignore — false positive, we know which template we are processing
    temp.process(emailContext, writer);
    return writer.toString();
  }
}
