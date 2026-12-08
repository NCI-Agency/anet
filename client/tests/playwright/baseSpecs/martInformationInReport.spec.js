import { expect, test } from "@playwright/test"
import MyReportsPageObject, { REPORT_STATES } from "../pages/myReports.page.js"
import { useSerialScenario } from "../pages/page.js"
import ShowReportPageObject from "../pages/report/showReport.page.js"

test.describe(() => {
  const REPORT_WITH_MART_INFO_UUID = "59be259b-30b9-4d04-9e21-e8ceb58cbe9c"
  let page, MyReports, ShowReport

  useSerialScenario(scenarioPage => {
    page = scenarioPage
    MyReports = new MyReportsPageObject(page)
    ShowReport = new ShowReportPageObject(page)
  })

  test("When displaying a report with MART information, we should see the MART information", async () => {
    await MyReports.open("arthur")
    await MyReports.selectReport(
      "A test report from Arthur",
      REPORT_STATES.PUBLISHED
    )

    const martFields = page.locator("#mart-fields")

    for (const text of [
      "MART information",
      "Location name",
      "MoD",
      "34.5201, 69.15597",
      "John Smith"
    ]) {
      await expect(martFields).toContainText(text)
    }
  })

  test("Should be able to interact with MART information", async () => {
    await ShowReport.open(REPORT_WITH_MART_INFO_UUID)
    await ShowReport.waitForShowReportToLoad()

    await expect(ShowReport.getUuid()).resolves.toBe(REPORT_WITH_MART_INFO_UUID)
    // Edit the report
    await (await ShowReport.getEditReportButton()).click()
    // MART Location name logic
    await expect(page.locator("#fg-mart-location-name")).toContainText(
      "Location name in MART: MoD"
    )
    await expect(page.locator("#fg-mart-location-on-map")).toContainText(
      "MART location shown on map"
    )
    await page.locator("#fg-mart-location-search").click()
    await expect(page.locator('input[name="location"]')).toHaveValue("MoD")
    await expect(page.locator("#location-popover")).toBeVisible()

    // MART attendees logic
    await expect(page.locator("#fg-mart-attendees")).toContainText("John Smith")
    await page.locator("#fg-mart-attendee-search-0").click()
    await expect(page.locator('input[name="reportPeople"]')).toHaveValue(
      "John Smith"
    )
    await expect(page.locator("#reportPeople-popover")).toBeVisible()
    await expect(page.locator("#reportPeople-popover")).toContainText(
      "Create a new person"
    )
  })
})
