import styled from "@emotion/styled"
import API from "api"
import axios from "axios"
import AppContext from "components/AppContext"
import EntityAvatarDisplay from "components/avatar/EntityAvatarDisplay"
import LinkTo from "components/LinkTo"
import Model from "components/Model"
import PollingContext from "components/PollingContext"
import { Person } from "models"
import { useContext, useEffect, useRef, useState } from "react"
import {
  Button,
  ButtonGroup,
  Dropdown,
  Modal,
  ToggleButton,
  ToggleButtonGroup
} from "react-bootstrap"
import Settings from "settings"
import utils from "utils"
import Version from "version"

const CONNECTION_INFO_COLORS = {
  newVersion: "black",
  error: "red"
}

interface TenantDisplayProps {
  tenant?: any
  boldface?: boolean
}

const TenantDisplay = ({ tenant, boldface }: TenantDisplayProps) => {
  if (!tenant) {
    return null
  }
  let tenantDisplay = tenant.name
  if (boldface) {
    tenantDisplay = <b>{tenantDisplay}</b>
  }
  if (tenant.status === Model.STATUS.INACTIVE) {
    tenantDisplay = <i>{tenantDisplay}</i>
  }
  return tenantDisplay
}

const css = {
  zIndex: 101,
  display: "flex",
  alignItems: "center"
}

async function selectTenant(tenant?: any) {
  const [authHeaderName, authHeaderValue] = API._getAuthHeader()
  return await axios.put(
    `/api/admin/selectTenant/${tenant?.uuid}`,
    {},
    { headers: { [authHeaderName]: authHeaderValue } }
  )
}

interface SecurityBannerProps {
  onLogout?: (...args: unknown[]) => unknown
}

const SecurityBanner = ({ onLogout }: SecurityBannerProps) => {
  const { currentUser, allTenants, loadAppData } = useContext(AppContext)
  const { connection } = useContext(PollingContext)
  const securityTextRef = useRef(null)
  const [bannerSideHeight, setBannerSideHeight] = useState(0)
  const [showModal, setShowModal] = useState(false)
  const [selectedTenant, setSelectedTenant] = useState(
    currentUser?.currentTenant
  )
  const securityTextHeight = securityTextRef.current?.clientHeight ?? 0

  useEffect(() => {
    setBannerSideHeight(securityTextHeight)
  }, [securityTextHeight])

  return (
    <>
      <SecurityBannerContainer className="bg-primary">
        <VersionBox id="bannerVersion">Version : {Version}</VersionBox>
        <SecurityTextContainer
          id="bannerSecurityText"
          ref={securityTextRef}
          bgc={utils.getColorForChoice(Settings.siteClassification)}
          sideHeight={bannerSideHeight}
        >
          <span className="fw-bold me-1">
            {utils.getPolicyAndClassificationForChoice(
              Settings.siteClassification
            )}
          </span>
          <span>
            {utils.getReleasableToForChoice(Settings.siteClassification)}
          </span>
        </SecurityTextContainer>
        <UserBox>
          {currentUser?.isPlatformAdmin() && (
            <Button
              id="bannerTenant"
              variant="outline-light me-1"
              onClick={() => setShowModal(true)}
            >
              Current tenant: <TenantDisplay tenant={selectedTenant} boldface />
            </Button>
          )}
          <Dropdown id="bannerUser" as={ButtonGroup}>
            <LinkTo
              modelType="Person"
              model={currentUser}
              button
              className="shadow-none"
              variant="primary"
              showIcon={false}
            >
              <EntityAvatarDisplay
                avatar={currentUser.entityAvatar}
                defaultAvatar={Person.relatedObjectType}
                width={25}
                height={25}
              />{" "}
              {Person.fullName(currentUser)}
            </LinkTo>
            {Settings.keycloakConfiguration.showLogoutLink && (
              <Dropdown.Toggle
                className="shadow-none"
                split
                id="dropdown-split-basic"
              />
            )}
            <Dropdown.Menu>
              <Dropdown.Item href="/api/logout" onClick={onLogout}>
                Sign out
              </Dropdown.Item>
            </Dropdown.Menu>
          </Dropdown>
        </UserBox>
      </SecurityBannerContainer>
      <ConnectionBanner connection={connection} />
      <SelectTenantModal
        title="Select tenant"
        tenants={allTenants}
        selectedTenant={selectedTenant}
        show={showModal}
        setShow={setShowModal}
        onConfirm={value => {
          selectTenant(value).then(() => loadAppData())
          setSelectedTenant(value)
          setShowModal(false)
        }}
      />
    </>
  )
}

const VersionBox = styled.h6`
  flex: 2 2 20%;
  text-align: left;
  margin: 0 20px;
  line-height: 40px;
  @media (max-width: 768px) {
    display: none;
  }
  font-size: 12px;
`

const UserBox = styled.h6`
  flex: 2 2 20%;
  display: flex;
  justify-content: flex-end;
  align-items: center;
  margin: 0 20px;
  line-height: 40px;
  font-size: 12px;
`

const SecurityTextContainer = styled.div`
  background: ${props => props.bgc};
  color: ${props => utils.getContrastYIQ(props.bgc, "black")};
  flex: 3 3 30%;
  margin-bottom: 10px;
  line-height: 25px;
  align-self: start;
  text-align: center;
  position: relative;
  &:before {
    content: "";
    border-right: ${props => `20px solid ${props.bgc}`};
    border-bottom: ${props => `${props.sideHeight}px solid transparent`};
    position: absolute;
    left: -20px;
    top: 0;
  }

  &:after {
    content: "";
    border-left: ${props => `20px solid ${props.bgc}`};
    border-bottom: ${props => `${props.sideHeight}px solid transparent`};
    position: absolute;
    right: -20px;
    top: 0;
  }
`

const SecurityBannerContainer = styled.div`
  display: flex;
  justify-content: space-between;
  align-items: center;
  color: white;
  z-index: 1050;
  position: relative;
`

interface ConnectionBannerProps {
  connection: any
}

const ConnectionBanner = ({ connection }: ConnectionBannerProps) => {
  let background = ""
  let newBanner = null
  if (connection.error) {
    background = CONNECTION_INFO_COLORS.error
    newBanner = <>{Settings.CONNECTION_ERROR_MSG}</>
  } else if (connection.newVersion) {
    background = CONNECTION_INFO_COLORS.newVersion
    newBanner = (
      <a
        href="/"
        onClick={event => {
          window.location.reload()
          event.preventDefault()
        }}
        style={{ color: "white" }}
      >
        {Settings.VERSION_CHANGED_MSG}
      </a>
    )
  }
  return !newBanner ? null : (
    <div className="banner" style={{ ...css, background }}>
      {newBanner}
    </div>
  )
}

interface CompactSecurityBannerProps {
  policyAndClassification: string
  releasableTo: string
  bannerId?: string
}

export const CompactSecurityBanner = ({
  policyAndClassification,
  releasableTo,
  bannerId
}: CompactSecurityBannerProps) => {
  return (
    <CompactBannerS className="banner">
      <span className="fw-bold me-1" id={bannerId}>
        {policyAndClassification}
      </span>
      <span>{releasableTo}</span>
    </CompactBannerS>
  )
}

const CompactBannerS = styled.div`
  color: black;
  display: flex;
  flex-direction: column;
`

interface SelectTenantModalProps {
  title: string
  tenants?: any[]
  selectedTenant?: any
  show: boolean
  setShow: (showModal: boolean) => void
  onConfirm: (...args: unknown[]) => void
}

const SelectTenantModal = ({
  title,
  tenants,
  selectedTenant,
  show,
  setShow,
  onConfirm
}: SelectTenantModalProps) => {
  return (
    <Modal
      backdrop="static"
      className="modal-top-right"
      size="sm"
      show={show}
      onHide={() => setShow(false)}
    >
      <Modal.Header closeButton>
        <Modal.Title>{title}</Modal.Title>
      </Modal.Header>
      <Modal.Body>
        <ToggleButtonGroup
          type="radio"
          name="select-tenant"
          vertical
          defaultValue={selectedTenant?.uuid}
        >
          {tenants?.map(tenant => (
            <ToggleButton
              key={tenant.uuid}
              id={tenant.uuid}
              value={tenant?.uuid}
              variant="outline-secondary"
              onClick={() => onConfirm(tenant)}
            >
              <TenantDisplay tenant={tenant} />
            </ToggleButton>
          ))}
        </ToggleButtonGroup>
      </Modal.Body>
      <Modal.Footer className="justify-content-end">
        <Button variant="outline-secondary" onClick={() => setShow(false)}>
          Cancel
        </Button>
      </Modal.Footer>
    </Modal>
  )
}

export default SecurityBanner
