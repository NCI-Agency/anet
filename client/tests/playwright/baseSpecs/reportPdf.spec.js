import { expect, test } from "@playwright/test"
import MyReportsPageObject, { REPORT_STATES } from "../pages/myReports.page.js"
import { useSerialScenario } from "../pages/page.js"

test.describe("Server-generated report PDF", () => {
  let page, MyReports
  useSerialScenario(scenarioPage => {
    page = scenarioPage
    MyReports = new MyReportsPageObject(page)
  })

  test.beforeEach(async () => {
    await MyReports.open("arthur")
    await MyReports.selectReport(
      "A test report from Arthur",
      REPORT_STATES.PUBLISHED
    )
  })

  test("opens the PDF in a new tab using the button immediately after Summary / Print", async () => {
    const pdfButton = page.locator('button[value="downloadPdf"]')
    await expect(pdfButton).toHaveText("PDF")
    await expect(
      page.locator('button[value="compactView"] + button[value="downloadPdf"]')
    ).toBeVisible()
    const popupPromise = page.waitForEvent("popup")
    // The tab loads the PDF URL itself, authenticated by the session cookie
    const responsePromise = page
      .context()
      .waitForEvent("response", response =>
        /\/api\/report\/[^/]+\/pdf$/.test(response.url())
      )
    await pdfButton.click()
    const popup = await popupPromise
    const response = await responsePromise
    expect(response.frame().page()).toBe(popup)
    expect(response.status()).toBe(200)
    expect(response.headers()["content-type"]).toContain("application/pdf")
    expect(response.headers()["cache-control"]).toContain("no-store")
    expect(response.headers()["content-disposition"]).toMatch(
      /^inline; filename="anet-report-[\da-f-]+\.pdf"$/
    )
    // The response body itself is not available to the test: depending on the
    // browser build, the tab hands it to its PDF viewer or saves it as a download
    const pdf = await page.context().request.get(response.url())
    expect((await pdf.body()).subarray(0, 5).toString()).toBe("%PDF-")
    await popup.close()
  })
})
