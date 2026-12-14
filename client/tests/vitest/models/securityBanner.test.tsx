import { render, screen } from "@testing-library/react"
import AppContext from "components/AppContext"
import PollingContext from "components/PollingContext"
import SecurityBanner from "components/SecurityBanner"
import { BrowserRouter } from "react-router"

const Wrapper = connection => {
  const currentUser = {}
  currentUser.name = "unit_test"
  currentUser.uuid = "unit_test_uuid"

  return (
    <BrowserRouter>
      <AppContext value={{ currentUser }}>
        <PollingContext value={{ connection }}>
          <SecurityBanner />
        </PollingContext>
      </AppContext>
    </BrowserRouter>
  )
}

describe("In the security banner", () => {
  it("We should be able to see connection error message when there is an error", () => {
    render(Wrapper({ error: true, newVersion: null }))
    const errorMsg = screen.getByText(/Connection to the server/)
    expect(errorMsg).toBeInTheDocument()
  })
  it("We should be able to see new version message when there is a new version", () => {
    render(Wrapper({ error: false, newVersion: "UNIT_TEST_VERSION" }))
    const versionMsg = screen.getByText(/There is a new version of ANET/)
    expect(versionMsg).toBeInTheDocument()
  })
  it("We should be able to see normal banner text when no error and no new version", () => {
    render(Wrapper({ error: false, newVersion: null }))
    const normalBanner = screen.getByText(/DEMO USE ONLY/)
    expect(normalBanner).toBeInTheDocument()

    // Other notifications should dissappear
    const errorMsg = screen.queryByText(/Connection to the server/)
    expect(errorMsg).toBeNull()
    const versionMsg = screen.queryByText(/There is a new version of ANET/)
    expect(versionMsg).toBeNull()
  })
})
