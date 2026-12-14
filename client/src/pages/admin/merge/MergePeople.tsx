import { gql } from "@apollo/client"
import { Callout } from "@blueprintjs/core"
import styled from "@emotion/styled"
import { DEFAULT_SEARCH_PROPS, PAGE_PROPS_NO_NAV } from "actions"
import API from "api"
import { PersonSimpleOverlayRow } from "components/advancedSelectWidget/AdvancedSelectOverlayRow"
import AdvancedSingleSelect from "components/advancedSelectWidget/AdvancedSingleSelect"
import AppContext from "components/AppContext"
import EntityAvatarDisplay from "components/avatar/EntityAvatarDisplay"
import CountryDisplay from "components/CountryDisplay"
import {
  customFieldsJSONString,
  mapReadonlyCustomFieldToComp
} from "components/CustomFields"
import DictionaryField from "components/DictionaryField"
import LinkTo from "components/LinkTo"
import MergeField from "components/MergeField"
import Messages from "components/Messages"
import {
  DEFAULT_CUSTOM_FIELDS_PARENT,
  MODEL_TO_OBJECT_TYPE,
  SENSITIVE_CUSTOM_FIELDS_PARENT
} from "components/Model"
import NavigationWarning from "components/NavigationWarning"
import {
  jumpToTop,
  mapPageDispatchersToProps,
  PageDispatchersPropType,
  useBoilerplate,
  usePageTitle
} from "components/Page"
import PositionsTable from "components/PositionsTable"
import PreviousPositions from "components/PreviousPositions"
import RichTextEditor from "components/RichTextEditor"
import UserTable from "components/UserTable"
import useMergeObjects, {
  ALIGN_OPTIONS,
  areAllSet,
  getActionButton,
  getOtherSide,
  isMergeFieldEmpty,
  isMergeFieldSelectedOrEmpty,
  MERGE_SIDES,
  mergedPersonIsValid,
  selectAllFields,
  setAMergedField,
  setMergeable
} from "mergeUtils"
import { Person } from "models"
import moment from "moment"
import { useContext, useEffect, useState } from "react"
import { Button, Col, Container, Form, Row } from "react-bootstrap"
import { legacy_connect as connect } from "react-redux"
import { useLocation, useNavigate } from "react-router"
import PEOPLE_ICON from "resources/people.png"
import Settings from "settings"
import utils from "utils"
import MergeEmailAddresses from "./MergeEmailAddresses"
import MergePhoneNumbers from "./MergePhoneNumbers"

const GQL_GET_PERSON = gql`
  query($uuid: String!) {
    person(uuid: $uuid) {
      ${Person.allFieldsQuery}
    }
  }
`

const GQL_MERGE_PERSON = gql`
  mutation (
    $loserUuid: String!
    $winnerPerson: PersonInput!
    $useWinnerPositionHistory: Boolean
  ) {
    mergePeople(
      loserUuid: $loserUuid
      winnerPerson: $winnerPerson
      useWinnerPositionHistory: $useWinnerPositionHistory
    )
  }
`

// The same fields as in the public profile
function getTenantProfileDictProps(fieldName: string) {
  const dictProps = Settings.fields.person[fieldName]
  return (
    dictProps && { ...dictProps, label: `${dictProps.label} (tenant profile)` }
  )
}

function getMergedUsers(person1: any, person2: any) {
  return [...(person1?.users ?? []), ...(person2?.users ?? [])]
}

function getPersonWithMergedUsers(person1: any, person2: any) {
  return {
    ...person1,
    users: getMergedUsers(person1, person2)
  }
}

function isUserWithoutTenant(person: any) {
  return !!person?.user && !person.tenant?.uuid
}

interface MergePeopleProps {
  pageDispatchers?: PageDispatchersPropType
}

const MergePeople = ({ pageDispatchers }: MergePeopleProps) => {
  const navigate = useNavigate()
  const { state } = useLocation()
  const initialLeftUuid = state?.initialLeftUuid
  const [isDirty, setIsDirty] = useState(false)
  const [saveError, setSaveError] = useState(null)
  const [sideUsedForHistory, setSideUsedForHistory] = useState(null)
  const [mergeState, dispatchMergeActions] = useMergeObjects(
    MODEL_TO_OBJECT_TYPE.Person
  )

  useBoilerplate({
    pageProps: PAGE_PROPS_NO_NAV,
    searchProps: DEFAULT_SEARCH_PROPS,
    pageDispatchers
  })
  usePageTitle("Merge People")

  if (!mergeState[MERGE_SIDES.LEFT] && initialLeftUuid) {
    API.query(GQL_GET_PERSON, {
      uuid: initialLeftUuid
    }).then(data => {
      const person = new Person(data.person)
      person.fixupFields()
      dispatchMergeActions(setMergeable(person, MERGE_SIDES.LEFT))
    })
  }
  const person1 = mergeState[MERGE_SIDES.LEFT]
  const person2 = mergeState[MERGE_SIDES.RIGHT]
  const mergedPerson = mergeState.merged

  useEffect(() => {
    setIsDirty(false)
  }, [person1, person2])
  useEffect(() => {
    setIsDirty(!!mergedPerson)
  }, [mergedPerson])

  return (
    <Container fluid>
      <NavigationWarning isBlocking={isDirty} />
      <Row>
        <Messages error={saveError} />
        <h4>Merge People Tool</h4>
      </Row>
      <Row>
        <Col md={4} id="left-merge-per-col">
          <PersonColumn
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
            align={ALIGN_OPTIONS.LEFT}
            label="Person 1"
            disabled={!!initialLeftUuid}
            setSideUsedForHistory={setSideUsedForHistory}
          />
        </Col>
        <Col md={4} id="mid-merge-per-col">
          <MidColTitle>
            {getActionButton(
              () => {
                dispatchMergeActions(
                  selectAllFields(
                    getPersonWithMergedUsers(person1, person2),
                    MERGE_SIDES.LEFT
                  )
                )
                dispatchMergeActions(
                  setAMergedField(
                    "pendingVerification",
                    person1.pendingVerification,
                    MERGE_SIDES.LEFT
                  )
                )
                dispatchMergeActions(
                  setAMergedField(
                    "obsoleteCountry",
                    person1.obsoleteCountry,
                    MERGE_SIDES.LEFT
                  )
                )
                setSideUsedForHistory(MERGE_SIDES.LEFT)
              },
              MERGE_SIDES.LEFT,
              mergeState,
              null,
              !areAllSet(person1, person2),
              "Use All"
            )}
            <h4 style={{ margin: "0" }}>Merged Person</h4>
            {getActionButton(
              () => {
                dispatchMergeActions(
                  selectAllFields(
                    getPersonWithMergedUsers(person2, person1),
                    MERGE_SIDES.RIGHT
                  )
                )
                dispatchMergeActions(
                  setAMergedField(
                    "pendingVerification",
                    person2.pendingVerification,
                    MERGE_SIDES.RIGHT
                  )
                )
                dispatchMergeActions(
                  setAMergedField(
                    "obsoleteCountry",
                    person2.obsoleteCountry,
                    MERGE_SIDES.RIGHT
                  )
                )
                setSideUsedForHistory(MERGE_SIDES.RIGHT)
              },
              MERGE_SIDES.RIGHT,
              mergeState,
              null,
              !areAllSet(person1, person2),
              "Use All"
            )}
          </MidColTitle>
          {!areAllSet(person1, person2) && (
            <div style={{ padding: "16px 5%" }}>
              <Callout intent="warning">
                Please select <strong>both</strong> people to proceed...
              </Callout>
            </div>
          )}
          {areAllSet(person1, person2) &&
            isUserWithoutTenant(person1) !== isUserWithoutTenant(person2) && (
              <UserWithoutTenantCallout
                unassigned={isUserWithoutTenant(person1) ? person1 : person2}
                kept={isUserWithoutTenant(person1) ? person2 : person1}
              />
            )}
          {areAllSet(person1, person2, mergedPerson) && (
            <fieldset>
              <MergeField
                label="UUID"
                value={mergedPerson.uuid}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="uuid"
                fieldSetsUuid={!isMergeFieldEmpty(mergeState, "uuid")}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <MergeField
                label="Avatar"
                value={
                  <EntityAvatarDisplay
                    avatar={mergedPerson.entityAvatar}
                    defaultAvatar={Person.relatedObjectType}
                    height={128}
                    width={128}
                    style={{
                      maxWidth: "100%",
                      display: "block",
                      margin: "0 auto"
                    }}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="entityAvatar"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.familyName}
                value={mergedPerson.familyName}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="familyName"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.givenName}
                value={mergedPerson.givenName}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="givenName"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.user}
                value={
                  <>
                    {utils.formatBoolean(mergedPerson.user, true)}
                    {mergedPerson.user && mergedPerson.pendingVerification && (
                      <em>pending verification</em>
                    )}
                  </>
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="user"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.users}
                value={
                  <UserTable
                    label={Settings.fields.person.users.label}
                    users={mergedPerson.users}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="users"
                showAction={false}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.tenant}
                value={mergedPerson.tenant?.name}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="tenant"
                showAction={false}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.tenantAccessRequest}
                value={mergedPerson.tenantAccessRequest?.name}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="tenantAccessRequest"
                showAction={false}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.position}
                value={
                  <LinkTo modelType="Position" model={mergedPerson.position} />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="position"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.additionalPositions}
                value={
                  <PositionsTable
                    label={Settings.fields.person.additionalPositions?.label}
                    positions={mergedPerson.additionalPositions}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="additionalPositions"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.prevPositions}
                value={
                  <PreviousPositions history={mergedPerson.previousPositions} />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="previousPositions"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.status}
                value={mergedPerson.status}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="status"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.emailAddresses}
                value={
                  <MergeEmailAddresses
                    label={Settings.fields.person.emailAddresses.label}
                    emailAddresses={mergedPerson.emailAddresses}
                    align={ALIGN_OPTIONS.CENTER}
                    mergeState={mergeState}
                    dispatchMergeActions={dispatchMergeActions}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="emailAddresses"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.phoneNumber}
                value={
                  <MergePhoneNumbers
                    label={Settings.fields.person.phoneNumber.label}
                    phoneNumber={mergedPerson.phoneNumber}
                    align={ALIGN_OPTIONS.CENTER}
                    mergeState={mergeState}
                    dispatchMergeActions={dispatchMergeActions}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="phoneNumber"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.rank}
                value={mergedPerson.rank}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="rank"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.gender}
                value={mergedPerson.gender}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="gender"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.country}
                value={
                  <CountryDisplay
                    country={mergedPerson.country}
                    obsoleteCountry={mergedPerson.obsoleteCountry}
                    plain
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="country"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.code}
                value={mergedPerson.code}
                align={ALIGN_OPTIONS.CENTER}
                fieldName="code"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.endOfTourDate}
                value={
                  mergedPerson.endOfTourDate &&
                  moment(mergedPerson.endOfTourDate).format(
                    Settings.dateFormats.forms.displayShort.date
                  )
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="endOfTourDate"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={Settings.fields.person.biography}
                value={
                  <RichTextEditor readOnly value={mergedPerson.biography} />
                }
                align={ALIGN_OPTIONS.CENTER}
                fieldName="biography"
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={getTenantProfileDictProps("emailAddresses")}
                fieldName="tenantProfile.emailAddresses"
                value={
                  <MergeEmailAddresses
                    label={Settings.fields.person.emailAddresses.label}
                    fieldName="tenantProfile.emailAddresses"
                    emailAddresses={mergedPerson.tenantProfile?.emailAddresses}
                    align={ALIGN_OPTIONS.CENTER}
                    mergeState={mergeState}
                    dispatchMergeActions={dispatchMergeActions}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={getTenantProfileDictProps("phoneNumber")}
                fieldName="tenantProfile.phoneNumber"
                value={
                  <MergePhoneNumbers
                    label={Settings.fields.person.phoneNumber.label}
                    fieldName="tenantProfile.phoneNumber"
                    phoneNumber={mergedPerson.tenantProfile?.phoneNumber}
                    align={ALIGN_OPTIONS.CENTER}
                    mergeState={mergeState}
                    dispatchMergeActions={dispatchMergeActions}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              <DictionaryField
                wrappedComponent={MergeField}
                dictProps={getTenantProfileDictProps("biography")}
                fieldName="tenantProfile.biography"
                value={
                  <RichTextEditor
                    readOnly
                    value={mergedPerson.tenantProfile?.biography}
                  />
                }
                align={ALIGN_OPTIONS.CENTER}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
              {Settings.fields.person.customFields &&
                Object.entries(Settings.fields.person.customFields).map(
                  ([fieldName, fieldConfig]: [string, object]) => (
                    <MergeField
                      key={fieldName}
                      label={fieldConfig.label || fieldName}
                      value={mapReadonlyCustomFieldToComp({
                        fieldConfig,
                        parentFieldName: DEFAULT_CUSTOM_FIELDS_PARENT,
                        key: fieldName,
                        values: mergedPerson,
                        hideLabel: true
                      })}
                      align={ALIGN_OPTIONS.CENTER}
                      fieldName={`${DEFAULT_CUSTOM_FIELDS_PARENT}.${fieldName}`}
                      mergeState={mergeState}
                      dispatchMergeActions={dispatchMergeActions}
                    />
                  )
                )}
              {Settings.fields.person.customSensitiveInformation &&
                Object.entries(
                  Settings.fields.person.customSensitiveInformation
                ).map(([fieldName, fieldConfig]: [string, object]) => (
                  <MergeField
                    key={fieldName}
                    label={fieldConfig.label || fieldName}
                    value={mapReadonlyCustomFieldToComp({
                      fieldConfig,
                      parentFieldName: SENSITIVE_CUSTOM_FIELDS_PARENT,
                      key: fieldName,
                      values: mergedPerson,
                      hideLabel: true,
                      hideTooltip:
                        !mergeState.selectedMap?.[
                          `${SENSITIVE_CUSTOM_FIELDS_PARENT}.${fieldName}`
                        ]
                    })}
                    align={ALIGN_OPTIONS.CENTER}
                    fieldName={`${SENSITIVE_CUSTOM_FIELDS_PARENT}.${fieldName}`}
                    mergeState={mergeState}
                    dispatchMergeActions={dispatchMergeActions}
                  />
                ))}
            </fieldset>
          )}
        </Col>
        <Col md={4} id="right-merge-per-col">
          <PersonColumn
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
            align={ALIGN_OPTIONS.RIGHT}
            label="Person 2"
            setSideUsedForHistory={setSideUsedForHistory}
          />
        </Col>
      </Row>
      <Row>
        <Button
          style={{ width: "98%", margin: "16px 1%" }}
          intent="primary"
          onClick={() => {
            setIsDirty(false)
            mergePeople()
          }}
          disabled={mergeState.notAllSet()}
        >
          Merge People
        </Button>
      </Row>
    </Container>
  )

  function mergePeople() {
    if (!mergedPersonIsValid(mergedPerson)) {
      return
    }
    const loser = mergedPerson.uuid === person1.uuid ? person2 : person1
    mergedPerson.customFields = customFieldsJSONString(mergedPerson)
    const winnerPerson = Person.filterClientSideFields(mergedPerson)

    // Figure out which history has been selected
    const winnerIsLeft = mergedPerson.uuid === person1.uuid
    const useWinnerPositionHistory =
      (sideUsedForHistory === ALIGN_OPTIONS.LEFT && winnerIsLeft) ||
      (sideUsedForHistory === ALIGN_OPTIONS.RIGHT && !winnerIsLeft)

    API.mutation(GQL_MERGE_PERSON, {
      loserUuid: loser.uuid,
      winnerPerson,
      useWinnerPositionHistory
    })
      .then(res => {
        if (res) {
          navigate(Person.pathFor({ uuid: mergedPerson.uuid }), {
            state: { success: "People merged. Displaying merged Person below." }
          })
        }
      })
      .catch(error => {
        setIsDirty(true)
        setSaveError(error)
        jumpToTop()
      })
  }
}

interface UserWithoutTenantCalloutProps {
  unassigned: any
  kept: any
}

// TP-51: e.g. a user who onboarded again after their username changed
const UserWithoutTenantCallout = ({
  unassigned,
  kept
}: UserWithoutTenantCalloutProps) => {
  const { currentUser } = useContext(AppContext)
  return (
    <div id="user-without-tenant" style={{ padding: "16px 5%" }}>
      <Callout intent="warning">
        {Person.fullName(unassigned)} doesn't belong to a tenant yet.{" "}
        {currentUser?.isPlatformAdmin()
          ? `Keep the UUID of ${Person.fullName(kept)}: they get the usernames of both, and their tenant and verification don't change.`
          : "Only a platform administrator can merge them."}
      </Callout>
    </div>
  )
}

const MidColTitle = styled.div`
  display: flex;
  height: 39px;
  margin-top: 19px;
  border-bottom: 1px solid #cccccc;
  border-top: 1px solid #cccccc;
  justify-content: space-between;
  align-items: center;
`

const ColTitle = styled(Form.Group)`
  height: 39px;
`

interface PersonColumnProps {
  align: "left" | "right"
  label: string
  disabled?: boolean
  mergeState?: any
  dispatchMergeActions?: (...args: unknown[]) => unknown
  setSideUsedForHistory: (...args: unknown[]) => unknown
}

const PersonColumn = ({
  align,
  label,
  disabled,
  mergeState,
  dispatchMergeActions,
  setSideUsedForHistory
}: PersonColumnProps) => {
  const { currentUser } = useContext(AppContext)
  const person = mergeState[align]
  const otherSide = mergeState[getOtherSide(align)]
  const idForPerson = label.replace(/\s+/g, "")

  const peopleFilters = {
    allPersons: {
      label: "All",
      queryVars: {
        hasTenant: false,
        tenantUuid: currentUser?.currentTenant?.uuid
      }
    }
  }

  return (
    <PersonCol>
      <label htmlFor={idForPerson} style={{ textAlign: align }}>
        {label}
      </label>
      <ColTitle controlId={idForPerson}>
        <AdvancedSingleSelect
          fieldName="person"
          placeholder="Select a person to merge"
          value={person}
          disabledValue={otherSide}
          overlayColumns={["Name"]}
          overlayRenderRow={PersonSimpleOverlayRow}
          filterDefs={peopleFilters}
          onChange={(value: any) => {
            value?.fixupFields()
            dispatchMergeActions(setMergeable(value, align))
          }}
          objectType={Person}
          valueFunc={Person.fullName}
          fields={Person.allFieldsQuery}
          addon={PEOPLE_ICON}
          disabled={disabled}
        />
      </ColTitle>
      {areAllSet(person) && (
        <fieldset>
          <MergeField
            label="UUID"
            fieldName="uuid"
            fieldSetsUuid={isMergeFieldSelectedOrEmpty(
              mergeState,
              "uuid",
              align
            )}
            value={person.uuid}
            align={align}
            action={() => {
              dispatchMergeActions(setAMergedField("uuid", person.uuid, align))
            }}
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          <MergeField
            label="Avatar"
            fieldName="entityAvatar"
            value={
              <EntityAvatarDisplay
                avatar={person.entityAvatar}
                defaultAvatar={Person.relatedObjectType}
                height={128}
                width={128}
                style={{
                  maxWidth: "100%",
                  display: "block",
                  margin: "0 auto"
                }}
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("entityAvatar", person.entityAvatar, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.familyName}
            fieldName="familyName"
            value={person.familyName}
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("familyName", person.familyName, align)
              )
            }}
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.givenName}
            fieldName="givenName"
            value={person.givenName}
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("givenName", person.givenName, align)
              )
            }}
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.user}
            fieldName="user"
            value={
              <>
                {utils.formatBoolean(person.user)}
                {person.user && person.pendingVerification && (
                  <em>pending verification</em>
                )}
              </>
            }
            align={align}
            action={() => {
              dispatchMergeActions(setAMergedField("user", person.user, align))
              dispatchMergeActions(
                setAMergedField(
                  "pendingVerification",
                  person.pendingVerification,
                  align
                )
              )
              dispatchMergeActions(
                setAMergedField(
                  "users",
                  person.user ? getMergedUsers(person, otherSide) : [],
                  align
                )
              )
              dispatchMergeActions(
                setAMergedField("tenant", person.tenant, align)
              )
              dispatchMergeActions(
                setAMergedField(
                  "tenantAccessRequest",
                  person.tenantAccessRequest,
                  align
                )
              )
            }}
            mergeState={mergeState}
            autoMerge={
              person.user === otherSide?.user &&
              person.pendingVerification === otherSide?.pendingVerification &&
              utils.isFromSameTenant(person, otherSide) &&
              person.tenantAccessRequest?.uuid ===
                otherSide.tenantAccessRequest?.uuid
            }
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.users}
            fieldName="users"
            value={
              <UserTable
                label={Settings.fields.person.users.label}
                users={person.users}
              />
            }
            align={align}
            showAction={false}
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.tenant}
            fieldName="tenant"
            value={person.tenant?.name}
            align={align}
            mergeState={mergeState}
            showAction={false}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.tenantAccessRequest}
            fieldName="tenantAccessRequest"
            value={person.tenantAccessRequest?.name}
            align={align}
            mergeState={mergeState}
            showAction={false}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.position}
            fieldName="position"
            value={<LinkTo modelType="Position" model={person.position} />}
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("position", person.position, align)
              )
              dispatchMergeActions(
                setAMergedField(
                  "additionalPositions",
                  person.additionalPositions,
                  align
                )
              )
              dispatchMergeActions(
                setAMergedField(
                  "previousPositions",
                  person.previousPositions,
                  align
                )
              )
              setSideUsedForHistory(align)
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.additionalPositions}
            fieldName="additionalPositions"
            value={
              <PositionsTable
                label={Settings.fields.person.additionalPositions?.label}
                positions={person.additionalPositions}
              />
            }
            align={align}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.prevPositions}
            fieldName="previousPositions"
            value={<PreviousPositions history={person.previousPositions} />}
            align={align}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.status}
            fieldName="status"
            value={person.status}
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("status", person.status, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.emailAddresses}
            fieldName="emailAddresses"
            value={
              <MergeEmailAddresses
                label={Settings.fields.person.emailAddresses.label}
                emailAddresses={person.emailAddresses}
                align={align}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("emailAddresses", person.emailAddresses, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.phoneNumber}
            fieldName="phoneNumber"
            value={
              <MergePhoneNumbers
                label={Settings.fields.person.phoneNumber.label}
                phoneNumber={person.phoneNumber}
                align={align}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("phoneNumber", person.phoneNumber, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.rank}
            fieldName="rank"
            value={person.rank}
            align={align}
            action={() => {
              dispatchMergeActions(setAMergedField("rank", person.rank, align))
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.gender}
            fieldName="gender"
            value={person.gender}
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("gender", person.gender, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.country}
            fieldName="country"
            value={
              <CountryDisplay
                country={person.country}
                obsoleteCountry={person.obsoleteCountry}
                plain
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("country", person.country, align)
              )
              dispatchMergeActions(
                setAMergedField(
                  "obsoleteCountry",
                  person.obsoleteCountry,
                  align
                )
              )
            }}
            mergeState={mergeState}
            autoMerge={
              person.country?.uuid === otherSide?.country?.uuid &&
              person.obsoleteCountry === otherSide?.obsoleteCountry
            }
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.code}
            fieldName="code"
            value={person.code}
            align={align}
            action={() => {
              dispatchMergeActions(setAMergedField("code", person.code, align))
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.endOfTourDate}
            fieldName="endOfTourDate"
            value={
              person.endOfTourDate &&
              moment(person.endOfTourDate).format(
                Settings.dateFormats.forms.displayShort.date
              )
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("endOfTourDate", person.endOfTourDate, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={Settings.fields.person.biography}
            fieldName="biography"
            value={<RichTextEditor readOnly value={person.biography} />}
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField("biography", person.biography, align)
              )
            }}
            mergeState={mergeState}
            autoMerge
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={getTenantProfileDictProps("emailAddresses")}
            fieldName="tenantProfile.emailAddresses"
            value={
              <MergeEmailAddresses
                label={Settings.fields.person.emailAddresses.label}
                fieldName="tenantProfile.emailAddresses"
                emailAddresses={person.tenantProfile?.emailAddresses}
                align={align}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField(
                  "tenantProfile.emailAddresses",
                  person.tenantProfile?.emailAddresses,
                  align
                )
              )
            }}
            autoMerge
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={getTenantProfileDictProps("phoneNumber")}
            fieldName="tenantProfile.phoneNumber"
            value={
              <MergePhoneNumbers
                label={Settings.fields.person.phoneNumber.label}
                fieldName="tenantProfile.phoneNumber"
                phoneNumber={person.tenantProfile?.phoneNumber}
                align={align}
                mergeState={mergeState}
                dispatchMergeActions={dispatchMergeActions}
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField(
                  "tenantProfile.phoneNumber",
                  person.tenantProfile?.phoneNumber,
                  align
                )
              )
            }}
            autoMerge
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          <DictionaryField
            wrappedComponent={MergeField}
            dictProps={getTenantProfileDictProps("biography")}
            fieldName="tenantProfile.biography"
            value={
              <RichTextEditor
                readOnly
                value={person.tenantProfile?.biography}
              />
            }
            align={align}
            action={() => {
              dispatchMergeActions(
                setAMergedField(
                  "tenantProfile.biography",
                  person.tenantProfile?.biography,
                  align
                )
              )
            }}
            autoMerge
            mergeState={mergeState}
            dispatchMergeActions={dispatchMergeActions}
          />
          {Settings.fields.person.customFields &&
            Object.entries(Settings.fields.person.customFields).map(
              ([fieldName, fieldConfig]: [string, object]) => (
                <MergeField
                  key={fieldName}
                  fieldName={`${DEFAULT_CUSTOM_FIELDS_PARENT}.${fieldName}`}
                  label={fieldConfig.label || fieldName}
                  value={mapReadonlyCustomFieldToComp({
                    fieldConfig,
                    parentFieldName: DEFAULT_CUSTOM_FIELDS_PARENT,
                    key: fieldName,
                    values: person,
                    hideLabel: true
                  })}
                  align={align}
                  action={() =>
                    dispatchMergeActions(
                      setAMergedField(
                        `${DEFAULT_CUSTOM_FIELDS_PARENT}.${fieldName}`,
                        person?.[DEFAULT_CUSTOM_FIELDS_PARENT]?.[fieldName],
                        align
                      )
                    )
                  }
                  mergeState={mergeState}
                  autoMerge
                  dispatchMergeActions={dispatchMergeActions}
                />
              )
            )}
          {Settings.fields.person.customSensitiveInformation &&
            Object.entries(
              Settings.fields.person.customSensitiveInformation
            ).map(([fieldName, fieldConfig]: [string, object]) => (
              <MergeField
                key={fieldName}
                fieldName={`${SENSITIVE_CUSTOM_FIELDS_PARENT}.${fieldName}`}
                label={fieldConfig.label || fieldName}
                value={mapReadonlyCustomFieldToComp({
                  fieldConfig,
                  parentFieldName: SENSITIVE_CUSTOM_FIELDS_PARENT,
                  key: fieldName,
                  values: person,
                  hideLabel: true
                })}
                align={align}
                action={() =>
                  dispatchMergeActions(
                    setAMergedField(
                      `${SENSITIVE_CUSTOM_FIELDS_PARENT}.${fieldName}`,
                      person?.[SENSITIVE_CUSTOM_FIELDS_PARENT]?.[fieldName],
                      align
                    )
                  )
                }
                mergeState={mergeState}
                autoMerge
                dispatchMergeActions={dispatchMergeActions}
              />
            ))}
        </fieldset>
      )}
    </PersonCol>
  )
}

const PersonCol = styled.div`
  width: 100%;
  display: flex;
  flex-direction: column;
  justify-content: flex-start;
`

export default connect(null, mapPageDispatchersToProps)(MergePeople)
