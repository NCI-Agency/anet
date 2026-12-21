package mil.dds.anet.test.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import mil.dds.anet.pdf.ReportPdfRenderer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

class ReportPdfRendererTest {
  @TempDir
  Path temporaryDirectory;

  @Test
  void rendererCannotReadHttpFilesOrXmlEntitiesEvenWithoutSanitizer() throws Exception {
    final var requests = new AtomicInteger();
    final var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      requests.incrementAndGet();
      exchange.sendResponseHeaders(404, -1);
      exchange.close();
    });
    server.start();
    try {
      final String url = "http://127.0.0.1:" + server.getAddress().getPort();
      final Path privateFile = temporaryDirectory.resolve("private.txt");
      Files.writeString(privateFile, "PRIVATE FILE CONTENT");
      final String html = String.format(String.join("\n",
          "<!DOCTYPE html [<!ENTITY secret SYSTEM \"%s\">]>",
          "<html><head><link rel=\"stylesheet\" href=\"%s/external.css\">",
          "<style>@import url('%s/import.css');",
          "@font-face { font-family: remote; src: url('%s/font.ttf'); }",
          "body { font-family: remote; background-image: url('%s/background.png'); }",
          "</style></head>",
          "<body><p>Visible &secret;</p><img src=\"%s/image.png\"><img src=\"%s\">",
          "<object data=\"%s/object.svg\" type=\"image/svg+xml\"></object>",
          "<a href=\"%s/link\">Web link</a><a href=\"file:///private.txt\">Forbidden link</a>",
          "<a href=\"file:///private.txt\" download=\"private.txt\">Forbidden embedded file</a>",
          "<p id=\"target\">Target</p>",
          "<a href=\"#target\" onclick=\"app.alert('unsafe')\">Script action</a>",
          "<a href=\"javascript:app.alert('unsafe')\">Script URI</a>", "</body></html>"),
          privateFile.toUri(), url, url, url, url, url, privateFile.toUri(), url, url);
      final var document = Jsoup.parse(html);
      try (var pdf = Loader.loadPDF(new ReportPdfRenderer().render(document, Set.of()))) {
        assertThat(new PDFTextStripper().getText(pdf)).contains("Visible")
            .doesNotContain("PRIVATE FILE CONTENT");
        assertThat(pdf.getDocumentCatalog().getNames()).isNull();
        assertThat(pdf.getPage(0).getResources().getXObjectNames()).isEmpty();
        assertThat(pdf.getPage(0).getAnnotations()).hasSize(1);
        final var link = (PDAnnotationLink) pdf.getPage(0).getAnnotations().getFirst();
        assertThat(((PDActionURI) link.getAction()).getURI()).isEqualTo(url + "/link");
      }
      assertThat(requests.get()).isZero();
    } finally {
      server.stop(0);
    }
  }

  @Test
  void rendersMailHtmlWithEmbeddedCidImagesOnly() throws Exception {
    final var image = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(
        new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png",
        image);
    final var embedded = attachment("1b9b0bcd-4bd4-4b38-9a4b-5bb3c4c2b0a1", "image/png");
    final var notAnImage = attachment("2b9b0bcd-4bd4-4b38-9a4b-5bb3c4c2b0a2", "text/plain");
    final var loaded = new java.util.ArrayList<String>();
    final String html = String.format(String.join("\n",
        "<html><head><style>body { font-size: 15px !important; display: flex; }",
        ".x { & .y { color: red; } }</style></head>",
        "<body><p class=\"security-banner\">Classification: PUBLIC</p>",
        "<h4 class=\"legend\">Report <a href=\"https://anet.example/reports/1\">intent</a></h4>",
        "<fieldset><div class=\"row\"><label class=\"col-sm-3 form-label\">Summary</label>",
        "<div class=\"col-sm-9\">Mail body text ✓ Ελληνικά Кириллица 👥🌐🖉</div></div></fieldset>",
        "<img src=\"cid:%s\"><img src=\"CID:%s\"><img src=\"cid:%s\">",
        "<img src=\"cid:3b9b0bcd-4bd4-4b38-9a4b-5bb3c4c2b0a3\"><img src=\"https://anet.example/x.png\">",
        "%s", "</body></html>"), embedded.getUuid(), embedded.getUuid(), notAnImage.getUuid(),
        "<p>filler</p>".repeat(120));
    final byte[] bytes =
        new ReportPdfRenderer().renderEmail(html, java.util.List.of(embedded, notAnImage), a -> {
          loaded.add(a.getUuid());
          return image.toByteArray();
        });
    try (var pdf = Loader.loadPDF(bytes)) {
      assertThat(pdf.getNumberOfPages()).isGreaterThan(1);
      final var mediaBox = pdf.getPage(0).getMediaBox();
      assertThat(mediaBox.getWidth()).isCloseTo(595f, org.assertj.core.data.Offset.offset(1f));
      final var text = new PDFTextStripper().getText(pdf);
      assertThat(text).contains("Mail body text", "Ελληνικά", "Кириллица", "Summary",
          "[Image not embedded in PDF]");
      // Emoji and symbols are rendered with the bundled fallback fonts, not as missing glyphs
      assertThat(text).contains("👥", "🌐", "🖉").doesNotContain("#");
      // The security banner of the mail is repeated at the top of every page
      for (int page = 1; page <= pdf.getNumberOfPages(); page++) {
        final var stripper = new PDFTextStripper();
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        assertThat(stripper.getText(pdf)).contains("Classification: PUBLIC");
      }
      assertThat(pdf.getPage(0).getResources().getXObjectNames()).isNotEmpty();
    }
    // Only the image attachment is loaded, once; non-image and unknown cids are not
    assertThat(loaded).containsExactly(embedded.getUuid());
  }

  @Test
  void mailKeepsItsStylesWhilePdfRendersWithoutCssWarnings() throws Exception {
    // The email itself keeps its styles for mail clients (flex, nested rules, …)
    assertThat(renderTemplateHead(false)).contains("display: flex", "& .rich-text-image",
        "font-family: -apple-system");

    // The PDF rendition leaves them out, so the renderer only gets the PDF stylesheet
    final String pdfHead = renderTemplateHead(true);
    assertThat(pdfHead).doesNotContain("<style");
    final String html =
        "<html>" + pdfHead + "<body><p class=\"security-banner\">Classification: PUBLIC</p>"
            + "<div class=\"row\"><label class=\"col-sm-3 form-label\">Intent</label>"
            + "<div class=\"col-sm-9\">Mail body text</div></div></body></html>";

    final var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger("com.openhtmltopdf");
    final var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      final byte[] bytes =
          new ReportPdfRenderer().renderEmail(html, java.util.List.of(), a -> null);
      try (var pdf = Loader.loadPDF(bytes)) {
        assertThat(new PDFTextStripper().getText(pdf)).contains("Intent", "Mail body text");
      }
    } finally {
      logger.detachAppender(appender);
    }
    assertThat(appender.list).filteredOn(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
        .extracting(ILoggingEvent::getFormattedMessage).isEmpty();
  }

  /** Renders the {@code <head>} of the report mail template, as email or as PDF rendition. */
  private static String renderTemplateHead(boolean forPdf) throws Exception {
    final String template = readResource("/emails/emailReport.ftlh");
    final String head = template.substring(template.indexOf("<head>"),
        template.indexOf("</head>") + "</head>".length());
    final var config =
        new freemarker.template.Configuration(freemarker.template.Configuration.VERSION_2_3_33);
    config.setClassForTemplateLoading(ReportPdfRendererTest.class, "/");
    final var out = new java.io.StringWriter();
    new freemarker.template.Template("emails/emailReportHead.ftlh", head, config)
        .process(java.util.Map.of("forPdf", forPdf), out);
    return out.toString();
  }

  private static String readResource(String name) throws java.io.IOException {
    try (var input = ReportPdfRendererTest.class.getResourceAsStream(name)) {
      assertThat(input).as(name).isNotNull();
      return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    }
  }

  @Test
  void rejectsOversizedMailHtml() {
    final String html = "x".repeat(5_000_001);
    org.assertj.core.api.Assertions
        .assertThatThrownBy(
            () -> new ReportPdfRenderer().renderEmail(html, java.util.List.of(), a -> null))
        .isInstanceOf(java.io.IOException.class);
  }

  private static mil.dds.anet.beans.Attachment attachment(String uuid, String mimeType) {
    final var attachment = new mil.dds.anet.beans.Attachment();
    attachment.setUuid(uuid);
    attachment.setMimeType(mimeType);
    return attachment;
  }
}
