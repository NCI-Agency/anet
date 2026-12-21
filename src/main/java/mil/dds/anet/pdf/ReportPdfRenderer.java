package mil.dds.anet.pdf;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceType;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.slf4j.Slf4jLogger;
import com.openhtmltopdf.util.XRLog;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AttachmentDao;
import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Converts the HTML output of a mail template into a PDF. The mail content is used as-is: a
 * paged-media stylesheet and a page header and footer are added, and {@code cid:} image references
 * are replaced by the image attachments embedded in the same email. No browser, network access, OS
 * fonts or temporary report files are needed.
 */
@Component
public class ReportPdfRenderer {
  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  static {
    // Log through SLF4J (logger names com.openhtmltopdf.*), so the logback configuration applies,
    // instead of OpenHTMLToPDF's own console handler
    XRLog.setLoggerImpl(new Slf4jLogger());
  }

  static final int MAX_HTML_LENGTH = 5_000_000;
  static final int MAX_IMAGE_BYTES = 5_000_000;
  static final int MAX_TOTAL_IMAGE_BYTES = 20_000_000;
  static final int MAX_IMAGES = 20;
  static final long MAX_IMAGE_PIXELS = 16_000_000;
  // OpenHTMLToPDF's built-in PdfBoxImage only supports the following:
  private static final Set<String> SUPPORTED_INLINE_IMAGE_TYPES = Set.of("image/png", "image/jpeg");
  private static final Set<String> ALLOWED_HYPERLINK_SCHEMES = Set.of("http", "https", "mailto");
  private static final String CID_PREFIX = "cid:";
  private static final String ASSETS = "/assets/";
  private static final String PDF_RESOURCES = "/pdf/";
  private static final String FONT_RESOURCES = PDF_RESOURCES + "fonts/";
  private static final String FONT_FAMILY = "LiberationSans";

  /**
   * Render mail HTML to PDF.
   *
   * @param html the processed mail template
   * @param attachments the attachments of the email; image attachments referenced as
   *        {@code cid:<uuid>} are embedded in the PDF
   * @param contentLoader loads the content of an attachment
   * @return the PDF
   */
  public byte[] renderEmail(String html, List<Attachment> attachments,
      Function<Attachment, byte[]> contentLoader) throws IOException {
    if (html == null || html.length() > MAX_HTML_LENGTH) {
      throw new IOException("Email HTML is missing or too large for PDF conversion");
    }
    // Parsed with jsoup, never as (untrusted) XML accepting external entities/DTDs.
    final Document document = Jsoup.parse(html);
    document.head().appendElement("style").text(readStylesheet());
    final Set<String> imageUris = embedImages(document, attachments, contentLoader);
    addPageHeaderAndFooter(document, imageUris);
    return render(document, imageUris);
  }

  /**
   * Like the GUI's printable view: the ANET logo and the classification at the top of every page,
   * and the classification at the bottom. The text is the mail's security banner, which is moved
   * from the document flow into the page header and footer.
   */
  private void addPageHeaderAndFooter(Document document, Set<String> imageUris) throws IOException {
    final Element banner = document.selectFirst(".security-banner");
    if (banner == null) {
      return;
    }
    final String classification = banner.text();
    banner.remove();
    final Element body = document.body();
    final Element footer = body.prependElement("div").addClass("pdf-footer").text(classification);
    final Element header = new Element("table").addClass("pdf-header");
    footer.before(header);
    final Element row = header.appendElement("tbody").appendElement("tr");
    final Element logoCell = row.appendElement("td").addClass("pdf-logo");
    try (var logo = getResource(ASSETS + "img/anet.png")) {
      if (logo != null) {
        final String uri =
            "data:image/png;base64," + Base64.getEncoder().encodeToString(logo.readAllBytes());
        imageUris.add(uri);
        logoCell.appendElement("img").attr("src", uri).attr("alt", "ANET");
      }
    }
    row.appendElement("td").addClass("pdf-classification").text(classification);
    row.appendElement("td").addClass("pdf-logo");
  }

  /** Renders a prepared document; only the given (data) image URIs may be loaded. */
  public byte[] render(Document document, Set<String> imageUris) throws IOException {
    try (var output = new ByteArrayOutputStream()) {
      // PDF link annotations bypass the resource resolver. Limit their schemes separately and
      // never allow HTML links to request PDF JavaScript actions or embedded file attachments.
      for (final var anchor : document.select("a")) {
        anchor.removeAttr("onclick").removeAttr("download");
        if (!isHyperlink(anchor.attr("href"))) {
          anchor.removeAttr("href");
        }
      }
      final var builder = new PdfRendererBuilder();
      builder.withW3cDocument(new W3CDom().fromJsoup(document), null);
      final BiPredicate<String, ExternalResourceType> allowResource =
          (uri, type) -> type == ExternalResourceType.IMAGE_RASTER && imageUris.contains(uri);
      builder.useExternalResourceAccessControl(allowResource,
          ExternalResourceControlPriority.RUN_BEFORE_RESOLVING_URI);
      builder.useExternalResourceAccessControl(allowResource,
          ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI);
      builder.useUriResolver((base, uri) -> imageUris.contains(uri) ? uri : null);
      // Explicit classpath suppliers are independent of the resource resolver. Do not accept
      // font paths or @font-face declarations from the HTML.
      addFont(builder, "Regular", 400, FontStyle.NORMAL);
      addFont(builder, "Bold", 700, FontStyle.NORMAL);
      addFont(builder, "Italic", 400, FontStyle.ITALIC);
      addFont(builder, "BoldItalic", 700, FontStyle.ITALIC);
      // Fallbacks for symbols and (monochrome) emoji used in the mail content and templates
      addFallbackFont(builder, "NotoSansSymbols2-Regular.ttf", "Report Symbols");
      addFallbackFont(builder, "NotoEmoji-Regular.ttf", "Report Emoji");
      builder.toStream(output);
      builder.run();
      return output.toByteArray();
    }
  }

  private Set<String> embedImages(Document document, List<Attachment> attachments,
      Function<Attachment, byte[]> contentLoader) {
    final Map<String, Attachment> byUuid = new HashMap<>();
    if (attachments != null) {
      attachments.stream().filter(Objects::nonNull).forEach(a -> byUuid.put(a.getUuid(), a));
    }
    final Map<String, String> dataUris = new HashMap<>();
    final Set<String> imageUris = new HashSet<>();
    int totalBytes = 0;
    for (final Element img : document.select("img")) {
      final String src = img.attr("src");
      final String uuid = src.regionMatches(true, 0, CID_PREFIX, 0, CID_PREFIX.length())
          ? src.substring(CID_PREFIX.length())
          : null;
      String dataUri = uuid == null ? null : dataUris.get(uuid);
      final Attachment attachment = uuid == null ? null : byUuid.get(uuid);
      if (dataUri == null && attachment != null && dataUris.size() < MAX_IMAGES
          && SUPPORTED_INLINE_IMAGE_TYPES
              .contains(Objects.toString(attachment.getMimeType(), ""))) {
        final byte[] bytes = contentLoader.apply(attachment);
        if (bytes != null && bytes.length <= MAX_IMAGE_BYTES
            && totalBytes + bytes.length <= MAX_TOTAL_IMAGE_BYTES && safeImageDimensions(bytes)) {
          dataUri = "data:" + attachment.getMimeType() + ";base64,"
              + Base64.getEncoder().encodeToString(bytes);
          dataUris.put(uuid, dataUri);
          imageUris.add(dataUri);
          totalBytes += bytes.length;
        }
      }
      if (dataUri != null) {
        img.attr("src", dataUri);
      } else {
        // Never let the renderer try to resolve anything else (remote, file, cid, …)
        img.replaceWith(new Element("span").addClass("pdf-image-unavailable")
            .text("[Image not embedded in PDF]"));
      }
    }
    return imageUris;
  }

  /** Loads attachment content for {@link #renderEmail}, bounded to the per-image limit. */
  public Function<Attachment, byte[]> contentLoader() {
    final AttachmentDao attachmentDao = ApplicationContextProvider.getEngine().getAttachmentDao();
    return attachment -> {
      try (var input = attachmentDao.getContentBlob(attachment.getUuid(), attachment.getMimeType())
          .getInputStream()) {
        return input.readNBytes(MAX_IMAGE_BYTES + 1);
      } catch (Exception e) {
        logger.warn("Could not read attachment {} for PDF", attachment.getUuid(), e);
        return null;
      }
    };
  }

  private boolean safeImageDimensions(byte[] bytes) {
    // Use memory only; ImageIO.createImageInputStream may create disk cache files.
    try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      final var readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) {
        return false;
      }
      final var reader = readers.next();
      try {
        reader.setInput(input);
        final int width = reader.getWidth(0);
        final int height = reader.getHeight(0);
        return width > 0 && height > 0 && (long) width * height <= MAX_IMAGE_PIXELS;
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      return false;
    }
  }

  private boolean isHyperlink(String uri) {
    if (uri == null) {
      return false;
    }
    try {
      final var scheme = URI.create(uri).getScheme();
      return scheme != null && ALLOWED_HYPERLINK_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private String readStylesheet() throws IOException {
    try (var css = getResource(PDF_RESOURCES + "report.css")) {
      if (css == null) {
        throw new IOException("Missing report PDF stylesheet");
      }
      return new String(css.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private void addFallbackFont(PdfRendererBuilder builder, String file, String family) {
    builder.useFont(() -> getResource(FONT_RESOURCES + file), family, 400, FontStyle.NORMAL, true);
  }

  private void addFont(PdfRendererBuilder builder, String variant, int weight, FontStyle style) {
    builder.useFont(() -> getResource(FONT_RESOURCES + FONT_FAMILY + "-" + variant + ".ttf"),
        "Report Sans", weight, style, true);
  }

  private @Nullable InputStream getResource(String file) {
    return getClass().getResourceAsStream(file);
  }
}
