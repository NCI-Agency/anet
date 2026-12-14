import {
  gqlAllAttachmentFields,
  gqlEntityFieldsMap
} from "constants/GraphQLDefinitions"
import { gql } from "@apollo/client"
import { Icon, IconSize } from "@blueprintjs/core"
import { IconNames } from "@blueprintjs/icons"
import { DEFAULT_PAGE_PROPS, DEFAULT_SEARCH_PROPS } from "actions"
import API from "api"
import AppContext from "components/AppContext"
import AssessmentResultsContainer from "components/assessments/AssessmentResultsContainer"
import AssignPositionModal from "components/AssignPositionModal"
import AttachmentContext from "components/Attachment/AttachmentContext"
import AttachmentsDetailView from "components/Attachment/AttachmentsDetailView"
import AuthorizationGroupTable from "components/AuthorizationGroupTable"
import EntityAvatarDisplay from "components/avatar/EntityAvatarDisplay"
import CountryDisplay from "components/CountryDisplay"
import { mapReadonlyCustomFieldsToComps } from "components/CustomFields"
import DictionaryField from "components/DictionaryField"
import EditAssociatedPositionsModal from "components/EditAssociatedPositionsModal"
import EditHistory from "components/EditHistory"
import EmailAddressTable from "components/EmailAddressTable"
import * as FieldHelper from "components/FieldHelper"
import Fieldset from "components/Fieldset"
import FindObjectsButton from "components/FindObjectsButton"
import GuidedTour from "components/GuidedTour"
import LinkTo from "components/LinkTo"
import Messages from "components/Messages"
import {
  DEFAULT_CUSTOM_FIELDS_PARENT,
  SENSITIVE_CUSTOM_FIELDS_PARENT
} from "components/Model"
import MovePersonToTenantModal from "components/MovePersonToTenantModal"
import NoTenantWarning from "components/NoTenantWarning"
import ObjectHistory from "components/ObjectHistory"
import {
  jumpToTop,
  mapPageDispatchersToProps,
  PageDispatchersPropType,
  SubscriptionIcon,
  useBoilerplate,
  usePageTitle
} from "components/Page"
import PhoneNumberTable from "components/PhoneNumberTable"
import PositionsTable from "components/PositionsTable"
import PreviousPositions from "components/PreviousPositions"
import RelatedObjectNotes from "components/RelatedObjectNotes"
import ReportCollection from "components/ReportCollection"
import RichTextEditor from "components/RichTextEditor"
import {
  getTenantProfileTitle,
  TENANT_PROFILE_FIELDS,
  TenantProfileInfo
} from "components/TenantProfile"
import UserTable from "components/UserTable"
import _isEmpty from "lodash/isEmpty"
import { Person, Position } from "models"
import moment from "moment"
import { personTour } from "pages/GuidedTour"
import { cloneElement, useContext, useEffect, useState } from "react"
import {
  Button,
  Col,
  Container,
  FormGroup,
  FormLabel,
  OverlayTrigger,
  Row,
  Table,
  Tooltip
} from "react-bootstrap"
import { legacy_connect as connect } from "react-redux"
import { Link, useLocation, useNavigate, useParams } from "react-router"
import Settings from "settings"
import utils from "utils"

const GQL_GET_PERSON = gql`
  query($uuid: String!) {
    person(uuid: $uuid) {
      ${Person.allFieldsQuery}
      authorizationGroups {
        ${gqlEntityFieldsMap.AuthorizationGroup}
      }
      attachments {
        ${gqlAllAttachmentFields}
      }
      ownerTenant {
        uuid
        name
      }
    }
  }
`

const GQL_UPDATE_PREVIOUS_POSITIONS = gql`
  mutation ($person: PersonInput!) {
    updatePersonHistory(person: $person)
  }
`

interface PersonShowProps {
  pageDispatchers?: PageDispatchersPropType
}

const PersonShow = ({ pageDispatchers }: PersonShowProps) => {
  const { currentUser, loadAppData } = useContext(AppContext)
  const navigate = useNavigate()
  const routerLocation = useLocation()
  const stateSuccess = routerLocation.state && routerLocation.state.success
  const [stateError, setStateError] = useState(
    routerLocation.state && routerLocation.state.error
  )
  const [attachments, setAttachments] = useState([])
  const [showAssignPositionModal, setShowAssignPositionModal] = useState(false)
  const [showAssociatedPositionsModal, setShowAssociatedPositionsModal] =
    useState(false)
  const [showHistoryModal, setShowHistoryModal] = useState(false)
  const [showMoveModal, setShowMoveModal] = useState(false)
  const [moveSuccess, setMoveSuccess] = useState(null)
  const { uuid } = useParams()
  const { loading, error, data, refetch } = API.useApiQuery(GQL_GET_PERSON, {
    uuid
  })
  const { done, result } = useBoilerplate({
    loading,
    error,
    modelName: "User",
    uuid,
    pageProps: DEFAULT_PAGE_PROPS,
    searchProps: DEFAULT_SEARCH_PROPS,
    pageDispatchers
  })
  usePageTitle(data?.person && Person.toString(data?.person))
  useEffect(() => {
    setAttachments(data?.person?.attachments || [])
  }, [data])
  if (done) {
    return result
  }
  if (data && data.person === null) {
    // User is not allowed to fetch this person;
    // could happen if someone (inadvertently) clears out their own domainUsername
    loadAppData()
    return null
  }
  if (data) {
    data.person[DEFAULT_CUSTOM_FIELDS_PARENT] = utils.parseJsonSafe(
      data.person.customFields
    )
    if (data.person.customSensitiveInformation) {
      // Add sensitive information fields to formCustomFields
      data.person[SENSITIVE_CUSTOM_FIELDS_PARENT] = utils.parseSensitiveFields(
        data.person.customSensitiveInformation
      )
    }
  }
  const person = new Person(data ? data.person : {})
  // The position for this person's counterparts
  const position = person.position

  // User can always edit themselves
  const isSelf = Person.isEqual(currentUser, person)
  // Admins can always edit anybody
  // Superusers can edit people in their org, their descendant orgs, or un-positioned people.
  const isPlatformAdmin = currentUser?.isPlatformAdmin()
  const isAdmin = currentUser?.isAdmin()
  const hasPosition = position?.uuid
  // When the person is not in a position, any superuser can assign them.
  const canAssignPosition = !hasPosition && currentUser.isSuperuser()
  // Only a platform administrator manages another platform administrator
  const isProtectedPlatformAdmin =
    position?.type === Position.TYPE.PLATFORM_ADMINISTRATOR && !isPlatformAdmin
  const canAdmin =
    // Admins can edit anybody
    isPlatformAdmin ||
    // ANET admins can edit people without tenant or in their own tenant
    (isAdmin &&
      !isProtectedPlatformAdmin &&
      utils.isFromNoOrSameTenant(currentUser, person))
  const canEdit =
    canAdmin ||
    (!isProtectedPlatformAdmin &&
      hasPosition &&
      currentUser.hasAdministrativePermissionsForOrganization(
        position.organization
      )) ||
    (!hasPosition && currentUser.isSuperuser())
  const canEditPosition = canEdit || canAssignPosition
  const canEditOrSelf = canEdit || isSelf
  const canAddPeriodicAssessment =
    Position.isRegular(position) &&
    (isPlatformAdmin ||
      currentUser.position.associatedPositions
        .filter(ap => ap.person)
        .map(ap => ap.person.uuid)
        .includes(person.uuid))
  const canAddOndemandAssessment = isPlatformAdmin
  const attachmentsEnabled = !Settings.fields.attachment.featureDisabled
  const avatar =
    attachments?.some(a => a.uuid === person?.entityAvatar?.attachmentUuid) &&
    person.entityAvatar

  const action = (
    <>
      {canAdmin && (
        <Link
          id="mergeWithOther"
          to="/admin/merge/people"
          state={{ initialLeftUuid: person.uuid }}
          className="btn btn-outline-secondary"
        >
          Merge with other person
        </Link>
      )}
      {isPlatformAdmin && !person.isPendingVerification() && (
        <Button
          id="moveToTenant"
          variant="outline-secondary"
          onClick={() => setShowMoveModal(true)}
        >
          Move to another tenant
        </Button>
      )}
      <Button value="compactView" variant="primary" onClick={onCompactClick}>
        Summary / Print
      </Button>
      {canEditOrSelf && (
        <LinkTo
          modelType="Person"
          model={person}
          edit
          button="primary"
          className="edit-person"
        >
          Edit
        </LinkTo>
      )}
      <FindObjectsButton
        objectLabel="Person"
        searchText={Person.fullName(person)}
      />
      <RelatedObjectNotes
        notes={person.notes}
        relatedObject={
          person.uuid && {
            relatedObjectType: Person.relatedObjectType,
            relatedObjectUuid: person.uuid,
            relatedObject: person
          }
        }
      />
      <ObjectHistory objectUuid={person.uuid} />
    </>
  )

  // An ANET user belongs to their membership tenant, anyone else to the owner of their record
  function getCurrentTenantUuid() {
    const personData: any = person
    return personData.user
      ? personData.tenant?.uuid
      : personData.ownerTenant?.uuid
  }

  const extraColElems = {
    position: getPositionActions()
  }

  // Keys of fields which should span over 2 columns
  const fullWidthFieldKeys = person.getFullWidthFields()

  const fullWidthFields = []
  const orderedFields = orderPersonFields()
    .filter(([el, key]) => {
      if (fullWidthFieldKeys.includes(key)) {
        fullWidthFields.push(cloneField([el, key], 2))
        return false
      }
      return true
    })
    .map(field => cloneField(field, 4))

  const numberOfFieldsUnderAvatar = person.getNumberOfFieldsInLeftColumn() || 6
  const leftColumnUnderAvatar = orderedFields.slice(
    0,
    numberOfFieldsUnderAvatar
  )
  const rightColumn = orderedFields.slice(numberOfFieldsUnderAvatar)

  return (
    <AttachmentContext value={person}>
      <div>
        <div className="float-end">
          <GuidedTour
            title="Take a guided tour of this person's page."
            tour={personTour}
            autostart={
              localStorage.newUser === "true" &&
              localStorage.hasSeenPersonTour !== "true"
            }
            onEnd={() => (localStorage.hasSeenPersonTour = "true")}
          />
        </div>
        {isPlatformAdmin && <NoTenantWarning person={person} />}
        <Messages error={stateError} success={moveSuccess ?? stateSuccess} />
        <div className="form-horizontal">
          <Fieldset
            id="info"
            title={
              <>
                {
                  <SubscriptionIcon
                    subscribedObjectType="people"
                    subscribedObjectUuid={person.uuid}
                    isSubscribed={person.isSubscribed}
                    updatedAt={person.updatedAt}
                    refetch={refetch}
                    setError={error => {
                      setStateError(error)
                      jumpToTop()
                    }}
                    persistent
                  />
                }{" "}
                {person.rank} {Person.fullName(person)}
              </>
            }
            action={action}
          />
          <Fieldset>
            <Container fluid>
              <Row>
                <Col md={6}>
                  <div className="text-center">
                    <EntityAvatarDisplay
                      avatar={avatar}
                      defaultAvatar={Person.relatedObjectType}
                    />
                  </div>
                  {person.user && (
                    <>
                      <DictionaryField
                        wrappedComponent={FieldHelper.ReadonlyField}
                        dictProps={Settings.fields.person.tenant}
                        field={{ name: "tenant" }}
                        humanValue={person.tenant?.name}
                        extraColElem={null}
                        labelColumnWidth={4}
                      />
                      {isSelf && person.tenantAccessRequest && (
                        <DictionaryField
                          wrappedComponent={FieldHelper.ReadonlyField}
                          dictProps={Settings.fields.person.tenantAccessRequest}
                          field={{ name: "tenantAccessRequest" }}
                          humanValue={person.tenantAccessRequest?.name}
                          extraColElem={null}
                          labelColumnWidth={4}
                        />
                      )}
                    </>
                  )}
                  {leftColumnUnderAvatar}
                </Col>
                <Col md={6}>{rightColumn}</Col>
              </Row>
              <Row>
                <Col md={12}>{fullWidthFields}</Col>
                {attachmentsEnabled && (
                  <Col md={12}>
                    <FieldHelper.ReadonlyField
                      field={{ name: "attachments" }}
                      label="Attachments"
                      humanValue={
                        <AttachmentsDetailView
                          attachments={attachments}
                          updateAttachments={setAttachments}
                          relatedObjectType={Person.relatedObjectType}
                          relatedObjectUuid={person.uuid}
                          allowEdit={canEditOrSelf}
                        />
                      }
                    />
                  </Col>
                )}
              </Row>
            </Container>
          </Fieldset>

          {person.tenantProfile && (
            <Fieldset
              id="tenant-profile"
              title={getTenantProfileTitle(data.person.ownerTenant?.name)}
            >
              <TenantProfileInfo tenantName={data.person.ownerTenant?.name} />
              {getTenantProfileFields()}
            </Fieldset>
          )}

          {canEditPosition && (
            <AssignPositionModal
              showModal={showAssignPositionModal}
              person={person}
              currentPosition={person?.position}
              primary
              onCancel={() => hideAssignPositionModal(false)}
              onSuccess={() => hideAssignPositionModal(true)}
            />
          )}

          {hasPosition && (
            <Fieldset
              title="Assigned counterparts"
              action={
                canEditOrSelf && (
                  <Button
                    onClick={() => setShowAssociatedPositionsModal(true)}
                    variant="outline-secondary"
                  >
                    Change assigned counterparts
                  </Button>
                )
              }
            >
              {renderCounterparts(position)}
              {canEditOrSelf && (
                <EditAssociatedPositionsModal
                  position={position}
                  showModal={showAssociatedPositionsModal}
                  onCancel={() => hideAssociatedPositionsModal(false)}
                  onSuccess={() => hideAssociatedPositionsModal(true)}
                />
              )}
            </Fieldset>
          )}
          {isPlatformAdmin && (
            <MovePersonToTenantModal
              person={person}
              currentTenantUuid={getCurrentTenantUuid()}
              showModal={showMoveModal}
              onCancel={() => setShowMoveModal(false)}
              onSuccess={() => {
                setShowMoveModal(false)
                setMoveSuccess("The person has been moved to another tenant")
                refetch()
              }}
            />
          )}
          {isPlatformAdmin && (
            <EditHistory
              historyEntityType="position"
              parentEntityUuid={person.uuid}
              mainTitle="Edit position history"
              initialHistory={person.previousPositions}
              showModal={showHistoryModal}
              setShowModal={setShowHistoryModal}
              setHistory={history => onSavePreviousPositions(history)}
            />
          )}
          <Fieldset title="Reports authored" id="reports-authored">
            <ReportCollection
              paginationKey={`r_authored_${uuid}`}
              queryParams={{
                authorUuid: uuid
              }}
              mapId="reports-authored"
            />
          </Fieldset>
          <Fieldset
            title={`Reports attended by ${Person.fullName(person)}`}
            id="reports-attended"
          >
            <ReportCollection
              paginationKey={`r_attended_${uuid}`}
              queryParams={{
                attendeeUuid: uuid
              }}
              mapId="reports-attended"
            />
          </Fieldset>
        </div>
        <AssessmentResultsContainer
          entity={person}
          entityType={Person}
          canAddPeriodicAssessment={canAddPeriodicAssessment}
          canAddOndemandAssessment={canAddOndemandAssessment}
          onUpdateAssessment={() => {
            loadAppData()
            refetch()
          }}
        />
      </div>
    </AttachmentContext>
  )

  // What only the tenant that owns the person can see
  function getTenantProfileFields() {
    const { tenantProfile } = person
    const canSeeAll =
      isSelf ||
      (canEdit &&
        (!data.person.ownerTenant ||
          data.person.ownerTenant.uuid === currentUser.currentTenant?.uuid))
    const humanValues = {
      emailAddresses: (
        <EmailAddressTable
          label={Settings.fields.person.emailAddresses?.label}
          emailAddresses={tenantProfile.emailAddresses}
        />
      ),
      phoneNumber: (
        <PhoneNumberTable
          label={Settings.fields.person.phoneNumber?.label}
          phoneNumber={tenantProfile.phoneNumber}
        />
      ),
      biography: <RichTextEditor readOnly value={tenantProfile.biography} />
    }
    const showPageFields = person.getShowPageFieldsOrdered()
    const sensitiveFields = mapReadonlyCustomFieldsToComps({
      fieldsConfig: person.getSensitiveFieldsOrderedAsObject(),
      parentFieldName: SENSITIVE_CUSTOM_FIELDS_PARENT,
      values: person
    })
    return [
      ...TENANT_PROFILE_FIELDS.filter(key => showPageFields.includes(key)).map(
        key => (
          <DictionaryField
            key={key}
            wrappedComponent={FieldHelper.ReadonlyField}
            dictProps={Settings.fields.person[key]}
            field={{ name: `tenantProfile.${key}` }}
            humanValue={
              canSeeAll ||
              // Without access, we can't tell whether there is any
              !Settings.fields.person[key]?.authorizationGroupUuids ||
              !_isEmpty(tenantProfile[key]) ? (
                humanValues[key]
              ) : (
                <em>Not available, or not shared with you</em>
              )
            }
            className={key === "biography" ? "tenant-biography" : undefined}
          />
        )
      ),
      ...showPageFields
        .filter(
          key =>
            sensitiveFields[key] &&
            Person.isAuthorized(
              currentUser,
              Person.customSensitiveInformation?.[key],
              key,
              person
            )
        )
        .map(key => cloneField([sensitiveFields[key], key], 2))
    ]
  }

  function orderPersonFields() {
    const mappedCustomFields = mapReadonlyCustomFieldsToComps({
      fieldsConfig: person.getCustomFieldsOrderedAsObject(),
      values: person
    })
    const mappedNonCustomFields = mapNonCustomFields()
    // map fields that have privileged access check to the condition
    const privilegedAccessedFields = {
      user: {
        accessCond: canAdmin
      },
      users: {
        accessCond: canAdmin
      }
    }

    return (
      person
        .getShowPageFieldsOrdered()
        // first filter if there is privileged accessed fields and its access condition is true
        .filter(key =>
          privilegedAccessedFields[key]
            ? privilegedAccessedFields[key].accessCond
            : true
        )
        // Also filter if somehow there is no field in both maps;
        // sensitive fields are in the tenant profile
        .filter(key => mappedNonCustomFields[key] || mappedCustomFields[key])
        // then map it to components and keys, keys used for React list rendering
        .map(key => [
          mappedNonCustomFields[key] || mappedCustomFields[key],
          key
        ])
    )
  }

  function cloneField([el, key], columnWidth) {
    return cloneElement(el, {
      key,
      extraColElem: extraColElems[key] || el.props.extraColElem || null,
      labelColumnWidth: columnWidth
    })
  }

  function mapNonCustomFields() {
    const classNameExceptions = {
      biography: "biography",
      position: "text-start"
    }

    // map fields that have specific human value
    const humanValuesExceptions = {
      authorizationGroups: (
        <AuthorizationGroupTable
          authorizationGroups={person.authorizationGroups}
          showDistributionList
          showForSensitiveInformation
        />
      ),
      biography: <RichTextEditor readOnly value={person.biography} />,
      user: utils.formatBoolean(person.user),
      users: (
        <UserTable
          label={Settings.fields.person.users.label}
          users={person.users}
        />
      ),
      phoneNumber: (
        <PhoneNumberTable
          label={Settings.fields.person.phoneNumber.label}
          phoneNumber={person.phoneNumber}
        />
      ),
      emailAddresses: (
        <EmailAddressTable
          label={Settings.fields.person.emailAddresses.label}
          emailAddresses={person.emailAddresses}
        />
      ),
      country: (
        <CountryDisplay
          country={person.country}
          obsoleteCountry={person.obsoleteCountry}
        />
      ),
      endOfTourDate:
        person.endOfTourDate &&
        moment(person.endOfTourDate).format(
          Settings.dateFormats.forms.displayShort.date
        ),
      position: getPositionHumanValue(),
      additionalPositions: (
        <PositionsTable
          label={Settings.fields.person.additionalPositions?.label}
          person={person}
          positions={person.additionalPositions}
          canEditPosition={canEditPosition}
          canAssignPosition={canAssignPosition}
          updateCallback={refetch}
        />
      ),
      prevPositions: getPrevPositionsHumanValue(),
      prevAdditionalPositions: getPrevAdditionalPositionsHumanValue(),
      status: Person.humanNameOfStatus(person.status)
    }
    return person.getNormalFieldsOrdered().reduce((accum, key) => {
      accum[key] = (
        <DictionaryField
          wrappedComponent={FieldHelper.ReadonlyField}
          dictProps={Settings.fields.person[key]}
          field={{ name: key, value: person[key] }}
          humanValue={humanValuesExceptions[key]}
          className={classNameExceptions[key]}
        />
      )

      return accum
    }, {})
  }

  function getPositionHumanValue() {
    return hasPosition ? (
      <>
        <LinkTo
          modelType="Position"
          model={position}
          className="position-name"
        />{" "}
        (
        <LinkTo modelType="Organization" model={position.organization} />)
      </>
    ) : (
      "<none>"
    )
  }

  function getPositionActions() {
    const editPositionButton =
      hasPosition && canEditPosition ? (
        <OverlayTrigger
          key="edit-position-overlay"
          placement="top"
          overlay={<Tooltip id="edit-position-tooltip">Edit Position</Tooltip>}
        >
          <span className="edit-position">
            <LinkTo
              modelType="Position"
              model={position}
              edit
              button="primary"
              showIcon={false}
              showAvatar={false}
            >
              <Icon size={IconSize.LARGE} icon={IconNames.EDIT} />
            </LinkTo>
          </span>
        </OverlayTrigger>
      ) : null

    const changePositionButton =
      hasPosition && canEditPosition ? (
        <OverlayTrigger
          key="change-position-overlay"
          placement="top"
          overlay={
            <Tooltip id="change-position-tooltip">
              Change Primary Position
            </Tooltip>
          }
        >
          <Button
            onClick={() => setShowAssignPositionModal(true)}
            className="change-assigned-position"
          >
            <Icon size={IconSize.LARGE} icon={IconNames.EXCHANGE} />
          </Button>
        </OverlayTrigger>
      ) : null

    const assignPositionButton = canAssignPosition ? (
      <OverlayTrigger
        key="assign-position-overlay"
        placement="top"
        overlay={
          <Tooltip id="assign-position-tooltip">
            Assign a Primary Position
          </Tooltip>
        }
      >
        <Button onClick={() => setShowAssignPositionModal(true)}>
          <Icon size={IconSize.LARGE} icon={IconNames.INSERT} />
        </Button>
      </OverlayTrigger>
    ) : null

    // if current user has no access for position actions return null so extraColElem will disappear
    if (!(editPositionButton || changePositionButton || assignPositionButton)) {
      return null
    }

    return (
      <>
        {editPositionButton}
        {changePositionButton}
        {assignPositionButton}
      </>
    )
  }

  function getPrevPositionsHumanValue() {
    return (
      <PreviousPositions
        history={person.previousPositions.filter(pp => pp.primary)}
        showPrimaryFlag={false}
        canEditHistory={isPlatformAdmin}
        action={() => setShowHistoryModal(true)}
      />
    )
  }

  function getPrevAdditionalPositionsHumanValue() {
    return (
      <PreviousPositions
        history={person.previousPositions.filter(pp => !pp.primary)}
        showPrimaryFlag={false}
        canEditHistory={isPlatformAdmin}
        action={() => setShowHistoryModal(true)}
      />
    )
  }

  function renderCounterparts(position) {
    return (
      (position.associatedPositions.length === 0 && (
        <em>{position.name} has no counterparts assigned</em>
      )) || (
        <FormGroup controlId="counterparts">
          <Col sm={4}>
            <FormLabel>Counterpart of</FormLabel>
          </Col>
          <Col sm={12}>
            <Table striped hover responsive>
              <thead>
                <tr>
                  <th>Name</th>
                  <th>Position</th>
                  <th>Organization</th>
                </tr>
              </thead>
              <tbody>
                {Position.map(position.associatedPositions, assocPos => (
                  <tr key={assocPos.uuid}>
                    <td>
                      {assocPos.person && (
                        <LinkTo modelType="Person" model={assocPos.person} />
                      )}
                    </td>
                    <td>
                      <LinkTo modelType="Position" model={assocPos} />
                    </td>
                    <td>
                      <LinkTo
                        modelType="Organization"
                        model={assocPos.organization}
                      />
                    </td>
                  </tr>
                ))}
              </tbody>
            </Table>
          </Col>
        </FormGroup>
      )
    )
  }

  function hideAssignPositionModal(success) {
    setShowAssignPositionModal(false)
    if (success) {
      refetch()
    }
  }

  function hideAssociatedPositionsModal(success) {
    setShowAssociatedPositionsModal(false)
    if (success) {
      refetch()
    }
  }

  function onCompactClick() {
    if (!_isEmpty(person)) {
      navigate("compact")
    }
  }

  function onSavePreviousPositions(history) {
    const newPerson = person.filterClientSideFields()
    newPerson.previousPositions = history
    API.mutation(GQL_UPDATE_PREVIOUS_POSITIONS, { person: newPerson })
      .then(() => {
        setStateError(null)
        refetch()
      })
      .catch(error => {
        setStateError(error)
        jumpToTop()
      })
  }
}

export default connect(null, mapPageDispatchersToProps)(PersonShow)
