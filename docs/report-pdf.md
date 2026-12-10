# Server-generated report PDFs

The report PDF is the **output of the report mail template** (`emails/emailReport.ftlh`),
converted to PDF on the server. The same conversion is used in two places:

1. **Archive email.** When `emailArchive.enabled` and `emailArchive.attachPdf` are set in the
   dictionary, the email sent to `emailArchive.addresses` for a published report gets the PDF
   as an attachment (`anet-report-<uuid>.pdf`). `attachPdf` is optional and defaults to
   `false`. The PDF does not replace the report in the email: the email body is still the full
   rendered template.

   ```yaml
   emailArchive:
     enabled: true
     attachPdf: true
     addresses:
       - archive@registry.nato.int
   ```
2. **GUI export.** On a report page, **PDF** (next to **Summary / Print**) opens the same
   PDF in a new browser tab, in the browser's PDF viewer. The tab requests the PDF URL itself;
   it is authenticated by the ANET session cookie, like attachment images. Errors (for example
   HTTP 503 when the server is busy) are shown as ANET's JSON error in that tab. The existing Summary / Print page is unchanged.

Other emails (including the report email that users send with **Email report**) do not get a
PDF attachment.

## How it works

- `EmailTemplateRenderer` builds the template context and renders a mail template to
  HTML. The email worker and the GUI export both use it, so their output is identical.
- `ReportEmail.attachPdf` marks the archive email; `ReportDao.sendReportToArchive` sets it
  from `emailArchive.attachPdf`. It is
  stored with the pending email, so the PDF is generated when the email worker sends it.
  `AnetEmailAction.getPdfAttachmentFileName` lets other email types opt in later.
- `AnetEmailWorker` renders the template once, uses it as the email body, and converts the
  same HTML to the PDF attachment. If the conversion fails, the failure is logged and the
  email is sent **without** the PDF. The conversion would fail the same way on every retry,
  and the body already contains the report, so holding the archive email back would not help.
- `ReportPdfRenderer` converts the HTML in-process with
  `io.github.openhtmltopdf:openhtmltopdf-pdfbox:1.2.4`. The mail content is used unchanged
  and nothing is left out. Only the presentation differs, to look like the GUI's printable view
  (Summary / Print) rather than an HTML page:
  - The template is rendered for the PDF with `forPdf` set. `emailReport.ftlh` then adds the
    engagement title of the printable view ("Engagement of … by … on … at …"). The email body
    itself is unchanged; its "Report <intent>" heading follows the title as the subtitle.
  - The renderer moves the mail's security banner into a page header (ANET logo and
    classification) and a footer, repeated on every page, with page numbers.
  - `src/main/resources/pdf/report.css` gives A4 pages, a centred title, label/value rows
    separated by thin rules, ruled section headings, and plain text instead of the email's
    boxes, coloured badges and workflow buttons. Attachments are small thumbnails with their
    full file names.
- Fonts are bundled in `src/main/resources/pdf/fonts`: Liberation Sans (text), with Noto Sans
  Symbols 2 and Noto Emoji (monochrome) as fallbacks for symbols and the emoji the templates use
  as icons. All are under the SIL Open Font License (`LICENSE`, `LICENSE-Noto`).
- `ReportPdfResource` serves the authenticated `GET /api/report/{uuid}/pdf`. It returns
  `application/pdf`, `Content-Disposition: inline` with the file name, and
  `Cache-Control: no-store`.
  `ReportPdfService` renders the report email for it.

No Chromium, LibreOffice, native converter, external conversion service or additional RHEL
package is used. OpenHTMLtoPDF and its transitive dependencies still need the deployment's
normal dependency, vulnerability and license review.

### Differences from the email as shown in a mail client

- The renderer supports CSS 2.1 plus paged media. The email's flex/grid and nested CSS rules
  are ignored, and the PDF stylesheet provides the equivalent print layout.
- Emoji are rendered in monochrome. Scripts the bundled fonts don't cover (for example Arabic
  shaping or CJK) can't be rendered.
- Only PNG and JPEG images that are embedded in the email (`cid:` references to its own
  attachments) are included. Any other image is replaced by "[Image not embedded in PDF]".

### Access control (GUI export)

The endpoint rejects new and unverified users. It returns 404 when the report doesn't exist
or the user's report-read filter (the same one the report query uses) doesn't allow access.
After that check, the template is rendered in the system-user context, just as the email
worker does. A user who can read a report can already send exactly this content with
**Email report**.

### Resource restrictions and bounds

The HTML is parsed with jsoup, never as untrusted XML. The renderer denies all external
resource loading, both before and after URI resolution. Only server-created data URIs for the
email's own image attachments can be loaded. Web and mail hyperlinks remain clickable but are
never fetched during generation. Script actions, file links and `download` attributes are
removed.

Limits per PDF:

- 5,000,000 characters of email HTML;
- 5,000,000 bytes and 16,000,000 pixels per embedded image;
- 20 embedded images, 20,000,000 total image bytes;
- two concurrent GUI exports per application instance. Further requests get HTTP 503 and can
  be retried. The email worker runs one email at a time.

## Verification

Focused backend tests, without a database:

```sh
./gradlew test --tests 'mil.dds.anet.test.pdf.*' -x pushPsqlImageData -x buildClient
```

Integration test for the archive attachment (needs the usual test DB, Keycloak and fake SMTP
server): `EmailTemplateTest.testReportArchiveTemplateHasPdfAttachment`.

`client/tests/playwright/baseSpecs/reportPdf.spec.js` checks against a prepared test server
that the GUI button opens the PDF in a new tab.
