import { gql } from "@apollo/client"
import { Icon, IconSize, Intent, Tooltip } from "@blueprintjs/core"
import { IconNames } from "@blueprintjs/icons"
import API from "api"
import {
  CountryOverlayRow,
  TenantOverlayRow
} from "components/advancedSelectWidget/AdvancedSelectOverlayRow"
import AdvancedSingleSelect from "components/advancedSelectWidget/AdvancedSingleSelect"
import AppContext from "components/AppContext"
import AttachmentContext from "components/Attachment/AttachmentContext"
import UploadAttachment from "components/Attachment/UploadAttachment"
import EntityAvatarComponent from "components/avatar/EntityAvatarComponent"
import CustomDateInput from "components/CustomDateInput"
import {
  CustomFieldsContainer,
  customFieldsJSONString,
  updateCustomSensitiveInformation
} from "components/CustomFields"
import DictionaryField from "components/DictionaryField"
import EmailAddressInputTable, {
  initializeEmailAddresses
} from "components/EmailAddressInputTable"
import * as FieldHelper from "components/FieldHelper"
import Fieldset from "components/Fieldset"
import { MessagesWithConflict } from "components/Messages"
import Model, { SENSITIVE_CUSTOM_FIELDS_PARENT } from "components/Model"
import NavigationWarning from "components/NavigationWarning"
import NoTenantWarning from "components/NoTenantWarning"
import ObjectHistory from "components/ObjectHistory"
import OptionListModal from "components/OptionListModal"
import { jumpToTop } from "components/Page"
import PhoneNumberInputTable from "components/PhoneNumberInputTable"
import RichTextEditor from "components/RichTextEditor"
import SimilarObjectsModal from "components/SimilarObjectsModal"
import {
  getTenantProfileTitle,
  PublicProfileInfo,
  TenantProfileInfo
} from "components/TenantProfile"
import TriggerableConfirm from "components/TriggerableConfirm"
import UserInputTable from "components/UserInputTable"
import { FastField, Field, Form, Formik, useFormikContext } from "formik"
import _isEmpty from "lodash/isEmpty"
import _isEqual from "lodash/isEqual"
import { Location, Person, Tenant } from "models"
import moment from "moment"
import pluralize from "pluralize"
import { useContext, useEffect, useRef, useState } from "react"
import * as React from "react"
import {
  Alert,
  Button,
  Col,
  FormCheck,
  FormGroup,
  FormLabel,
  FormSelect,
  Row,
  Tab,
  Tabs
} from "react-bootstrap"
import { useLocation, useNavigate } from "react-router"
import { toast } from "react-toastify"
import Settings from "settings"
import { useDebouncedCallback } from "use-debounce"
import utils from "utils"

const GQL_CREATE_PERSON = gql`
  mutation ($person: PersonInput!) {
    createPerson(person: $person) {
      uuid
    }
  }
`
const GQL_UPDATE_SELF = gql`
  mutation ($person: PersonInput!, $force: Boolean) {
    updateMe(person: $person, force: $force)
  }
`
const GQL_UPDATE_PERSON = gql`
  mutation ($person: PersonInput!, $force: Boolean) {
    updatePerson(person: $person, force: $force)
  }
`
const GQL_GET_PERSON_COUNT = gql`
  query ($personQuery: PersonSearchQueryInput) {
    personList(query: $personQuery) {
      totalCount
    }
  }
`

const MIN_CHARS_FOR_DUPLICATES = 2

const cleanPhoneNumbers = phoneNumber =>
  (phoneNumber ?? [])
    .filter(pn => pn?.details?.trim())
    .map(pn => ({ ...pn, type: pn.type?.trim() }))

const PUBLIC_TAB = "public"
const TENANT_TAB = "tenant"

const isTenantProfileError = fieldName =>
  ["tenantProfile", SENSITIVE_CUSTOM_FIELDS_PARENT].includes(fieldName)

interface ProfileTabsProps {
  tenantName?: string
  tenantProfile?: React.ReactNode
  children: React.ReactNode
}

// TP-52: what everybody can see is kept apart from what is for the tenant only
const ProfileTabs = ({
  tenantName,
  tenantProfile,
  children
}: ProfileTabsProps) => {
  const [activeTab, setActiveTab] = useState(PUBLIC_TAB)
  const { errors, submitCount, isValidating } = useFormikContext()
  const handledSubmitCount = useRef(0)
  useEffect(() => {
    if (submitCount === handledSubmitCount.current || isValidating) {
      return
    }
    handledSubmitCount.current = submitCount
    // Don't leave the user with errors on the other tab only
    const tabs = Object.keys(errors).map(fieldName =>
      isTenantProfileError(fieldName) ? TENANT_TAB : PUBLIC_TAB
    )
    if (tabs.length > 0) {
      setActiveTab(tab => (tabs.includes(tab) ? tab : tabs[0]))
    }
  }, [errors, submitCount, isValidating])

  if (!tenantProfile) {
    return children
  }
  return (
    <Tabs
      id="person-profile-tabs"
      activeKey={activeTab}
      onSelect={tab => setActiveTab(tab)}
    >
      <Tab eventKey={PUBLIC_TAB} title="Public profile" className="pt-3">
        <PublicProfileInfo />
        {children}
      </Tab>
      <Tab
        eventKey={TENANT_TAB}
        title={getTenantProfileTitle(tenantName)}
        className="pt-3"
      >
        {tenantProfile}
      </Tab>
    </Tabs>
  )
}

interface ContactDetailsFieldsProps {
  profile: any
  // Empty for the public profile
  parentFieldName: string
}

const ContactDetailsFields = ({
  profile,
  parentFieldName
}: ContactDetailsFieldsProps) => {
  const prefix = parentFieldName && `${parentFieldName}.`
  return (
    <>
      <DictionaryField
        wrappedComponent={FastField}
        as="div"
        dictProps={Settings.fields.person.emailAddresses}
        component={FieldHelper.SpecialField}
        widget={
          <EmailAddressInputTable
            fieldArrayName={`${prefix}emailAddresses`}
            emailAddresses={profile.emailAddresses}
          />
        }
      />
      <DictionaryField
        wrappedComponent={FastField}
        as="div"
        dictProps={Settings.fields.person.phoneNumber}
        name={`${prefix}phoneNumber`}
        component={FieldHelper.SpecialField}
        widget={
          <PhoneNumberInputTable
            fieldArrayName={`${prefix}phoneNumber`}
            phoneNumber={profile.phoneNumber}
          />
        }
      />
    </>
  )
}

interface BiographyFieldProps {
  name: string
  value?: string
  className: string
}

const BiographyField = ({ name, value, className }: BiographyFieldProps) => {
  const { setFieldTouched, setFieldValue } = useFormikContext()
  return (
    <DictionaryField
      wrappedComponent={FastField}
      dictProps={Settings.fields.person.biography}
      name={name}
      component={FieldHelper.SpecialField}
      value={value}
      onChange={newValue => {
        // prevent initial unnecessary render of RichTextEditor
        if (!_isEqual(newValue, value)) {
          setFieldValue(name, newValue)
        }
      }}
      onHandleBlur={() => {
        // validation will be done by setFieldValue
        setFieldTouched(name, true, false)
      }}
      widget={
        <RichTextEditor
          className={className}
          placeholder={Settings.fields.person.biography?.placeholder}
        />
      }
    />
  )
}

interface PersonFormProps {
  initialValues: any
  title?: string
  edit?: boolean
  forOnboarding?: boolean
  saveText?: string
  notesComponent?: React.ReactNode
  // The tenant that owns the person
  tenantName?: string
}

const PersonForm = ({
  edit = false,
  forOnboarding = false,
  title = "",
  saveText = "Save Person",
  initialValues,
  notesComponent,
  tenantName
}: PersonFormProps) => {
  const routerLocation = useLocation()
  const { loadAppData, currentUser, allTenants } = useContext(AppContext)
  const navigate = useNavigate()
  const confirmHasReplacementButton = useRef(null)
  const [error, setError] = useState(null)
  const [attachmentList, setAttachmentList] = useState(
    initialValues?.attachments
  )
  const [showWrongPersonModal, setShowWrongPersonModal] = useState(false)
  const [wrongPersonOptionValue, setWrongPersonOptionValue] = useState(null)
  const [showSimilarPeople, setShowSimilarPeople] = useState(false)
  const [showSimilarPeopleMessage, setShowSimilarPeopleMessage] =
    useState(false)
  const [personGivenName, setPersonGivenName] = useState(
    initialValues?.givenName
  )
  const [personFamilyName, setPersonFamilyName] = useState(
    initialValues?.familyName
  )
  // redirect first time users to the homepage in order to be able to use onboarding
  const [onSaveRedirectToHome, setOnSaveRedirectToHome] = useState(false)
  const isPlatformAdmin = currentUser?.isPlatformAdmin()
  const isAdmin = currentUser?.isAdmin()
  const attachmentsEnabled =
    !Settings.fields.attachment.featureDisabled && !forOnboarding
  const attachmentEditEnabled =
    attachmentsEnabled &&
    (!Settings.fields.attachment.restrictToAdmins ||
      currentUser.isPlatformAdmin())
  const avatarMimeTypes = Settings.fields.attachment.fileTypes
    .filter(fileType => fileType.avatar)
    .map(fileType => fileType.mimeType)
  initialValues.emailAddresses = initializeEmailAddresses(
    initialValues.emailAddresses
  )
  initialValues.phoneNumber = initialValues.phoneNumber ?? []
  if (!edit || forOnboarding || initialValues.tenantProfile) {
    initialValues.tenantProfile = {
      emailAddresses: initializeEmailAddresses(
        initialValues.tenantProfile?.emailAddresses
      ),
      phoneNumber: initialValues.tenantProfile?.phoneNumber ?? [],
      biography: initialValues.tenantProfile?.biography ?? ""
    }
  }
  const statusButtons = [
    {
      id: "statusActiveButton",
      value: Model.STATUS.ACTIVE,
      label: "ACTIVE"
    },
    {
      id: "statusInactiveButton",
      value: Model.STATUS.INACTIVE,
      label: "INACTIVE"
    }
  ]
  const genderOptions = [
    {
      label: "Not Specified",
      value: "NOT SPECIFIED"
    },
    {
      label: "Male",
      value: "MALE"
    },
    {
      label: "Female",
      value: "FEMALE"
    }
  ]
  const countryFilters = {
    allCountries: {
      label: "All countries",
      queryVars: { type: Location.LOCATION_TYPES.COUNTRY }
    }
  }
  const tenantsFilters = {
    allTenants: {
      label: "All Tenants",
      list: allTenants
    }
  }
  const activeTenants = allTenants?.filter(
    t => t?.status === Model.STATUS.ACTIVE
  )
  const defaultTenant = activeTenants?.length === 1 ? activeTenants[0] : null
  // Only a platform administrator can move someone who belongs to a tenant to another one
  const belongsToTenant = edit && !!initialValues.tenant?.uuid
  if (forOnboarding && belongsToTenant) {
    // A returning user can only be admitted to the tenant they still belong to
    initialValues.tenantAccessRequest = initialValues.tenant
  } else if (forOnboarding && !initialValues.tenantAccessRequest) {
    initialValues.tenantAccessRequest = defaultTenant
  }
  const checkPotentialDuplicatesDebounced = useDebouncedCallback(
    checkPotentialDuplicates,
    400
  )
  useEffect(() => {
    checkPotentialDuplicatesDebounced(personGivenName, personFamilyName)
  }, [checkPotentialDuplicatesDebounced, personGivenName, personFamilyName])

  return (
    <Formik
      onSubmit={onSubmit}
      validationSchema={
        isPlatformAdmin
          ? Person.yupAdminSchema
          : forOnboarding
            ? Person.yupOnboardingSchema
            : Person.yupSchema
      }
      initialValues={initialValues}
    >
      {({
        isSubmitting,
        dirty,
        setFieldValue,
        setFieldTouched,
        values,
        validateForm,
        resetForm,
        setSubmitting,
        submitForm
      }) => {
        const isSelf = Person.isEqual(currentUser, values)
        const isPendingVerification = Person.isPendingVerification(values)
        const endOfTourDateInPast =
          values.endOfTourDate && values.endOfTourDate <= Date.now()
        const willAutoKickPosition =
          values.status === Model.STATUS.INACTIVE &&
          getNumberOfPositions(values) > 0
        const authorizedSensitiveFields =
          currentUser &&
          Person.getAuthorizedSensitiveFields(
            currentUser,
            Person.customSensitiveInformation,
            values
          )
        const ranks = Settings.fields.person.ranks || []
        const unselectedTenants = allTenants?.filter(
          t => t.uuid !== values?.tenant?.uuid
        )
        const tenantAccessRequestsFilters = {
          allTenants: {
            label: "Unselected Tenants",
            list: unselectedTenants
          }
        }
        // ANET admin can edit people without tenant or in their own tenant
        const isAdminAndCanEditPerson =
          !isPlatformAdmin &&
          isAdmin &&
          utils.isFromNoOrSameTenant(currentUser, values)
        if (isAdminAndCanEditPerson && !values?.tenant?.uuid) {
          // ANET admin can only create new people in their own tenant
          values.tenant = currentUser?.tenant
        }
        // admins can edit all persons,
        // superusers for their organization hierarchy or position-less people,
        // and the user themselves when onboarding
        const canEditName =
          isPlatformAdmin ||
          isAdminAndCanEditPerson ||
          currentUser?.hasAdministrativePermissionsForOrganization(
            values?.position?.organization
          ) ||
          (!values?.position?.uuid && currentUser?.isSuperuser()) ||
          ((isPendingVerification || !edit) && isSelf)
        // admins and superusers with edit permissions can change status to INACTIVE,
        // only admins can change back to ACTIVE (but nobody can change status of self!)
        const disableStatusChange =
          (initialValues.status === Model.STATUS.INACTIVE &&
            !isPlatformAdmin) ||
          isPendingVerification ||
          isSelf
        const imageAttachments = attachmentList?.filter(a =>
          avatarMimeTypes.includes(a.mimeType)
        )
        const fullName = Person.fullName(values)
        const nameMessage = "This is not " + (isSelf ? "me" : fullName)
        const modalTitle = `It is possible that the information of ${fullName} is out of date. Please help us identify if any of the following is the case:`
        const confirmLabel =
          wrongPersonOptionValue === "needNewAccount"
            ? "Yes, I would like to inactivate my predecessor's account and set up a new one for myself"
            : "Yes, I would like to inactivate this account"
        const action = (
          <>
            <Button
              key="submit"
              variant="primary"
              onClick={submitForm}
              disabled={isSubmitting}
            >
              {saveText}
            </Button>
            {notesComponent}
            {edit && !forOnboarding && (
              <ObjectHistory objectUuid={values.uuid} />
            )}
          </>
        )

        return (
          <AttachmentContext value={values}>
            <div>
              {isPlatformAdmin && <NoTenantWarning person={values} />}
              <NavigationWarning isBlocking={dirty && !isSubmitting} />
              <Form className="form-horizontal" method="post">
                <MessagesWithConflict
                  error={error}
                  objectType="Person"
                  onCancel={onCancel}
                  onConfirm={() => {
                    resetForm({ values, isSubmitting: true })
                    onSubmit(values, { resetForm, setSubmitting }, true)
                  }}
                />
                <Fieldset title={title} action={action} />
                <ProfileTabs
                  tenantName={tenantName}
                  tenantProfile={
                    !forOnboarding &&
                    values.tenantProfile && (
                      <>
                        <TenantProfileInfo tenantName={tenantName} />
                        <Fieldset title="Additional information">
                          <ContactDetailsFields
                            profile={values.tenantProfile}
                            parentFieldName="tenantProfile"
                          />
                          <BiographyField
                            name="tenantProfile.biography"
                            value={values.tenantProfile.biography}
                            className="tenant-biography"
                          />
                        </Fieldset>
                        {!_isEmpty(authorizedSensitiveFields) && (
                          <Fieldset
                            title="Sensitive information"
                            id="sensitive-fields"
                          >
                            <CustomFieldsContainer
                              fieldsConfig={authorizedSensitiveFields}
                              parentFieldName={SENSITIVE_CUSTOM_FIELDS_PARENT}
                              formikProps={{
                                setFieldTouched,
                                setFieldValue,
                                values,
                                validateForm
                              }}
                            />
                          </Fieldset>
                        )}
                      </>
                    )
                  }
                >
                  <Fieldset>
                    {/* Main Row for the first FieldSet */}
                    <Row>
                      {edit && (
                        /* Col contains the avatar and edit button */
                        <Col lg={4} xl={3} className="text-center">
                          <EntityAvatarComponent
                            initialAvatar={initialValues.entityAvatar}
                            relatedObjectType="people"
                            relatedObjectUuid={initialValues.uuid}
                            relatedObjectName={Person.fullName(initialValues)}
                            editMode={attachmentEditEnabled}
                            imageAttachments={imageAttachments}
                          />
                        </Col>
                      )}
                      {/* Col contains the rest of the fields for the first FieldSet */}
                      <Col
                        lg={8}
                        xl={9}
                        className="d-flex flex-column justify-content-center"
                      >
                        <FormGroup>
                          <Row style={{ marginBottom: "1rem" }}>
                            <Col sm={2} as={FormLabel} htmlFor="familyName">
                              Name
                            </Col>
                            <Col sm={7}>
                              <Row>
                                <Col>
                                  <DictionaryField
                                    wrappedComponent={Field}
                                    dictProps={Settings.fields.person.givenName}
                                    name="givenName"
                                    component={FieldHelper.InputFieldNoLabel}
                                    display="inline"
                                    disabled={!canEditName}
                                    onChange={event => {
                                      setFieldValue(
                                        "givenName",
                                        event.target.value
                                      )
                                      setPersonGivenName(event.target.value)
                                    }}
                                  />
                                </Col>{" "}
                                <Col>
                                  <DictionaryField
                                    wrappedComponent={Field}
                                    dictProps={
                                      Settings.fields.person.familyName
                                    }
                                    name="familyName"
                                    component={FieldHelper.InputFieldNoLabel}
                                    display="inline"
                                    disabled={!canEditName}
                                    onChange={event => {
                                      setFieldValue(
                                        "familyName",
                                        event.target.value
                                      )
                                      setPersonFamilyName(event.target.value)
                                    }}
                                  />
                                </Col>
                              </Row>
                            </Col>
                            {showSimilarPeopleMessage && (
                              <Col>
                                <Button
                                  variant="outline-secondary"
                                  onClick={() => setShowSimilarPeople(true)}
                                >
                                  <Icon
                                    icon={IconNames.WARNING_SIGN}
                                    intent={Intent.WARNING}
                                    size={IconSize.STANDARD}
                                    style={{ margin: "0 6px" }}
                                  />
                                  Possible Duplicates
                                </Button>
                              </Col>
                            )}

                            {!forOnboarding && edit && (
                              <Col>
                                <TriggerableConfirm
                                  onConfirm={async () => {
                                    // Have to wait until field value is updated before we can submit the form
                                    await setFieldValue(
                                      "status",
                                      Model.STATUS.INACTIVE
                                    )
                                    setOnSaveRedirectToHome(
                                      wrongPersonOptionValue ===
                                        "needNewAccount"
                                    )
                                    await submitForm()
                                  }}
                                  title="Confirm to reset account"
                                  body="Are you sure you want to reset this account?"
                                  confirmText={confirmLabel}
                                  cancelText="No, I am not entirely sure at this point"
                                  variant="warning"
                                  buttonLabel="Reset account"
                                  buttonClassName="visually-hidden"
                                  buttonRef={confirmHasReplacementButton}
                                />
                                <Button
                                  id="wrongPerson"
                                  variant="outline-secondary"
                                  onClick={() => setShowWrongPersonModal(true)}
                                >
                                  {nameMessage}
                                </Button>
                                <OptionListModal
                                  title={modalTitle}
                                  showModal={showWrongPersonModal}
                                  onCancel={() => hideWrongPersonModal(null)}
                                  onSuccess={optionValue =>
                                    hideWrongPersonModal(optionValue)
                                  }
                                >
                                  {(isSelf && (
                                    <div>
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="needNewAccount"
                                        label={
                                          <>
                                            <em>{fullName}</em> has left and is
                                            replaced by me. I need to set up a
                                            new account.
                                          </>
                                        }
                                        id="wrongPerson-needNewAccount"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="haveAccount"
                                        label={
                                          <>
                                            <em>{fullName}</em> has left and is
                                            replaced by me. I already have an
                                            account.
                                          </>
                                        }
                                        id="wrongPerson-haveAccount"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="transferAccount"
                                        label={
                                          <>
                                            <em>{fullName}</em> is still active,
                                            but this should be my account.
                                          </>
                                        }
                                        id="wrongPerson-transferAccount"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="misspelledName"
                                        label={
                                          <>
                                            I am <em>{fullName}</em>, but my
                                            name is misspelled.
                                          </>
                                        }
                                        id="wrongPerson-misspelledName"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="otherError"
                                        label="Something else is wrong."
                                        id="wrongPerson-otherError"
                                      />
                                    </div>
                                  )) || (
                                    <div>
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="leftVacant"
                                        label={
                                          <>
                                            <em>{fullName}</em> has left and the
                                            position is vacant.
                                          </>
                                        }
                                        id="wrongPerson-leftVacant"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="hasReplacement"
                                        label={
                                          <>
                                            <em>{fullName}</em> has left and has
                                            a replacement.
                                          </>
                                        }
                                        id="wrongPerson-hasReplacement"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="misspelledName"
                                        label={
                                          <>
                                            The name of <em>{fullName}</em> is
                                            misspelled.
                                          </>
                                        }
                                        id="wrongPerson-misspelledName"
                                      />
                                      <FormCheck
                                        type="radio"
                                        name="wrongPerson"
                                        value="otherError"
                                        label="Something else is wrong."
                                        id="wrongPerson-otherError"
                                      />
                                    </div>
                                  )}
                                </OptionListModal>
                              </Col>
                            )}
                          </Row>
                        </FormGroup>

                        {!forOnboarding &&
                          (isPlatformAdmin || isAdminAndCanEditPerson) && (
                            <>
                              <DictionaryField
                                wrappedComponent={FastField}
                                dictProps={Settings.fields.person.user}
                                name="user"
                                component={
                                  FieldHelper.RadioButtonToggleGroupField
                                }
                                buttons={[
                                  {
                                    id: "isUser",
                                    value: true,
                                    label: "Yes"
                                  },
                                  {
                                    id: "isNotUser",
                                    value: false,
                                    label: "No"
                                  }
                                ]}
                                onChange={value => setFieldValue("user", value)}
                              >
                                {values.user && (
                                  <Alert variant="warning">
                                    Creating a user in ANET could result in
                                    duplicate accounts if this person logs in
                                    later. If you notice duplicate accounts you
                                    should take action.
                                  </Alert>
                                )}
                              </DictionaryField>

                              {values.user && (
                                <DictionaryField
                                  wrappedComponent={FastField}
                                  as="div"
                                  dictProps={Settings.fields.person.users}
                                  component={FieldHelper.SpecialField}
                                  extraColElem={
                                    <span className="text-danger">
                                      Be careful when editing this field; you
                                      might lock someone out.
                                    </span>
                                  }
                                  widget={
                                    <UserInputTable users={values.users} />
                                  }
                                />
                              )}
                            </>
                          )}

                        {values.user && (
                          <>
                            <DictionaryField
                              wrappedComponent={FastField}
                              dictProps={Settings.fields.person.tenant}
                              name="tenant"
                              component={FieldHelper.SpecialField}
                              onChange={value => {
                                // validation will be done by setFieldValue
                                setFieldTouched("tenant", true, false) // onBlur doesn't work when selecting an option
                                setFieldValue("tenant", value)
                              }}
                              widget={
                                <AdvancedSingleSelect
                                  fieldName="tenant"
                                  placeholder={
                                    Settings.fields.person.tenant.placeholder
                                  }
                                  value={values.tenant}
                                  overlayColumns={["Name", "Status"]}
                                  overlayRenderRow={TenantOverlayRow}
                                  filterDefs={tenantsFilters}
                                  objectType={Tenant}
                                  fields={Tenant.autocompleteQuery}
                                  valueKey="name"
                                  disabled={!isPlatformAdmin || belongsToTenant}
                                />
                              }
                            />

                            {(forOnboarding || isSelf) &&
                              !belongsToTenant &&
                              !_isEmpty(unselectedTenants) && (
                                <DictionaryField
                                  wrappedComponent={Field}
                                  dictProps={
                                    Settings.fields.person.tenantAccessRequest
                                  }
                                  name="tenantAccessRequest"
                                  component={FieldHelper.SpecialField}
                                  onChange={value => {
                                    // validation will be done by setFieldValue
                                    setFieldTouched(
                                      "tenantAccessRequest",
                                      true,
                                      false
                                    ) // onBlur doesn't work when selecting an option
                                    setFieldValue("tenantAccessRequest", value)
                                  }}
                                  widget={
                                    <AdvancedSingleSelect
                                      fieldName="tenantAccessRequest"
                                      placeholder={
                                        Settings.fields.person
                                          .tenantAccessRequest.placeholder
                                      }
                                      value={values.tenantAccessRequest}
                                      overlayColumns={["Name", "Status"]}
                                      overlayRenderRow={TenantOverlayRow}
                                      filterDefs={tenantAccessRequestsFilters}
                                      objectType={Tenant}
                                      fields={Tenant.autocompleteQuery}
                                      valueKey="name"
                                    />
                                  }
                                />
                              )}
                          </>
                        )}

                        {disableStatusChange ? (
                          <DictionaryField
                            wrappedComponent={FastField}
                            dictProps={Settings.fields.person.status}
                            name="status"
                            component={FieldHelper.ReadonlyField}
                            humanValue={Person.humanNameOfStatus(values.status)}
                          />
                        ) : (
                          <DictionaryField
                            wrappedComponent={Field}
                            dictProps={Settings.fields.person.status}
                            name="status"
                            component={FieldHelper.RadioButtonToggleGroupField}
                            buttons={statusButtons}
                            onChange={value => setFieldValue("status", value)}
                          >
                            {willAutoKickPosition && (
                              <Alert variant="warning">
                                <p>
                                  {`Setting this person to inactive will automatically remove them
+                               from the following ${pluralize("position", getNumberOfPositions(values))}:`}
                                </p>

                                <ul className="mb-0">
                                  {values.position?.name && (
                                    <li>
                                      <strong>{values.position.name}</strong>
                                    </li>
                                  )}

                                  {values.additionalPositions?.map(p => (
                                    <li key={p.id ?? p.name}>
                                      <strong>{p.name}</strong>
                                    </li>
                                  ))}
                                </ul>
                              </Alert>
                            )}
                          </DictionaryField>
                        )}
                      </Col>
                    </Row>
                  </Fieldset>

                  <Fieldset title="Additional information">
                    {/* During onboarding, contact details start in the tenant profile */}
                    <ContactDetailsFields
                      profile={forOnboarding ? values.tenantProfile : values}
                      parentFieldName={forOnboarding ? "tenantProfile" : ""}
                    />
                    <DictionaryField
                      wrappedComponent={FastField}
                      dictProps={Settings.fields.person.rank}
                      name="rank"
                      component={FieldHelper.SpecialField}
                      widget={
                        <FormSelect>
                          <option />
                          {ranks.map(rank => (
                            <option key={rank.value} value={rank.value}>
                              {rank.value}{" "}
                              {rank.description && ` - ( ${rank.description} )`}
                            </option>
                          ))}
                        </FormSelect>
                      }
                    />
                    <DictionaryField
                      wrappedComponent={FastField}
                      dictProps={Settings.fields.person.gender}
                      name="gender"
                      component={FieldHelper.SpecialField}
                      widget={
                        <FormSelect>
                          <option />
                          {genderOptions.map(genderOption => (
                            <option
                              key={genderOption.value}
                              value={genderOption.value}
                            >
                              {genderOption.label}
                            </option>
                          ))}
                        </FormSelect>
                      }
                    />
                    <DictionaryField
                      wrappedComponent={Field}
                      dictProps={Settings.fields.person.country}
                      name="country"
                      component={FieldHelper.SpecialField}
                      onChange={value => {
                        // validation will be done by setFieldValue
                        setFieldTouched("country", true, false) // onBlur doesn't work when selecting an option
                        setFieldValue("country", value)
                        if (value) {
                          setFieldValue("obsoleteCountry", null, false)
                        }
                      }}
                      widget={
                        <AdvancedSingleSelect
                          fieldName="country"
                          placeholder={
                            Settings.fields.person.country.placeholder
                          }
                          value={values.country}
                          overlayColumns={[
                            Settings.fields.location.name?.label,
                            Settings.fields.location.digram?.label,
                            Settings.fields.location.trigram?.label
                          ]}
                          overlayRenderRow={CountryOverlayRow}
                          filterDefs={countryFilters}
                          objectType={Location}
                          fields={Location.autocompleteQuery}
                          valueKey="name"
                          addon={<Icon icon={IconNames.FLAG} />}
                        />
                      }
                      extraColElem={
                        values.obsoleteCountry ? (
                          <>
                            <Tooltip
                              content="Click here if the new value is correct, or select the correct value on the left."
                              intent={Intent.PRIMARY}
                            >
                              <Button
                                variant="link"
                                onClick={() => {
                                  setFieldValue("obsoleteCountry", null)
                                  toast.info(
                                    `Cleared out old value for ${Settings.fields.person.country?.label}; don't forget to save!`
                                  )
                                }}
                              >
                                <em>old value: {values.obsoleteCountry}</em>
                              </Button>
                            </Tooltip>
                          </>
                        ) : undefined
                      }
                    />
                    <DictionaryField
                      wrappedComponent={FastField}
                      dictProps={Settings.fields.person.code}
                      name="code"
                      component={FieldHelper.InputField}
                      disabled={!isAdmin}
                    />
                    <DictionaryField
                      wrappedComponent={FastField}
                      dictProps={Settings.fields.person.endOfTourDate}
                      name="endOfTourDate"
                      component={FieldHelper.SpecialField}
                      value={values.endOfTourDate}
                      onChange={value => {
                        setFieldTouched("endOfTourDate", true, false) // onBlur doesn't work when selecting a date
                        setFieldValue(
                          "endOfTourDate",
                          value && moment(value).endOf("day").toDate()
                        )
                      }}
                      onBlur={() => setFieldTouched("endOfTourDate")}
                      widget={
                        <CustomDateInput id="endOfTourDate" canClearSelection />
                      }
                    >
                      {endOfTourDateInPast && (
                        <Alert variant="warning">
                          Be aware that the end of tour date is in the past.
                        </Alert>
                      )}
                    </DictionaryField>
                    {!forOnboarding && (
                      <BiographyField
                        name="biography"
                        value={values.biography}
                        className="biography"
                      />
                    )}

                    {edit && attachmentEditEnabled && (
                      <Field
                        name="uploadAttachments"
                        label="Attachments"
                        component={FieldHelper.SpecialField}
                        widget={
                          <UploadAttachment
                            attachments={attachmentList}
                            updateAttachments={setAttachmentList}
                            relatedObjectType={Person.relatedObjectType}
                            relatedObjectUuid={values.uuid}
                          />
                        }
                        onHandleBlur={() => {
                          setFieldTouched("uploadAttachments", true, false)
                        }}
                      />
                    )}
                  </Fieldset>

                  {!forOnboarding && !_isEmpty(Person.customFields) && (
                    <Fieldset title="Person information" id="custom-fields">
                      <CustomFieldsContainer
                        fieldsConfig={Person.customFields}
                        formikProps={{
                          setFieldTouched,
                          setFieldValue,
                          values,
                          validateForm
                        }}
                      />
                    </Fieldset>
                  )}
                </ProfileTabs>
                {showSimilarPeople && (
                  <SimilarObjectsModal
                    objectType="Person"
                    userInput={Person.fullName(values)}
                    onCancel={() => {
                      setShowSimilarPeople(false)
                    }}
                  />
                )}

                <div className="submit-buttons">
                  <div>
                    <Button variant="outline-secondary" onClick={onCancel}>
                      Cancel
                    </Button>
                  </div>
                  <div>
                    <Button
                      id="formBottomSubmit"
                      variant="primary"
                      onClick={submitForm}
                      disabled={isSubmitting}
                    >
                      {saveText}
                    </Button>
                  </div>
                </div>
              </Form>
            </div>
          </AttachmentContext>
        )
      }}
    </Formik>
  )

  function onCancel() {
    navigate(-1)
  }

  function onSubmit(values, form, force) {
    save(values, form, force)
      .then(response => onSubmitSuccess(response, values, form))
      .catch(error => {
        setError(error)
        form.setSubmitting(false)
        jumpToTop()
      })
  }

  async function onSubmitSuccess(response, values, form) {
    // reset the form to latest values
    // to avoid unsaved changes prompt if it somehow becomes dirty
    form.resetForm({ values, isSubmitting: true })
    if (onSaveRedirectToHome) {
      localStorage.clear()
      localStorage.newUser = "true"
      await loadAppData()
      navigate("/")
    } else {
      const updateOperation = forOnboarding ? "updateMe" : "updatePerson"
      const operation = edit ? updateOperation : "createPerson"
      const person = new Person({
        uuid: response[operation].uuid
          ? response[operation].uuid
          : initialValues.uuid
      })
      if (Person.isEqual(currentUser, values)) {
        await loadAppData()
      }
      if (forOnboarding && !Settings.automaticallyAllowAllNewUsers) {
        navigate("/onboarding/show", {
          state: { success: "Your profile was updated" }
        })
      } else {
        if (!edit) {
          navigate(Person.pathForEdit(person), { replace: true })
        }
        const nextUrl = routerLocation.state?.nextUrl || Person.pathFor(person)
        navigate(nextUrl, {
          state: { success: "Person saved" }
        })
      }
    }
  }

  function save(values, form, force) {
    const person = Person.filterClientSideFields(new Person(values))
    person.phoneNumber = cleanPhoneNumbers(person.phoneNumber)
    person.tenantProfile = values.tenantProfile && {
      ...values.tenantProfile,
      phoneNumber: cleanPhoneNumbers(values.tenantProfile.phoneNumber)
    }
    if (values.pendingVerification && Settings.automaticallyAllowAllNewUsers) {
      person.pendingVerification = false
    }
    person.country = utils.getReference(person.country)
    person.tenantAccessRequest =
      belongsToTenant && !forOnboarding
        ? null
        : Tenant.filterClientSideFields(person.tenantAccessRequest)
    person.tenant = Tenant.filterClientSideFields(person.tenant)
    person.customSensitiveInformation = updateCustomSensitiveInformation(values)
    person.customFields = customFieldsJSONString(values)
    const updateMutation = forOnboarding ? GQL_UPDATE_SELF : GQL_UPDATE_PERSON
    return API.mutation(edit ? updateMutation : GQL_CREATE_PERSON, {
      person,
      force
    })
  }

  function hideWrongPersonModal(optionValue) {
    setShowWrongPersonModal(false)
    setWrongPersonOptionValue(optionValue)
    if (optionValue) {
      // do something useful with optionValue
      switch (optionValue) {
        case "needNewAccount":
        case "leftVacant":
        case "hasReplacement":
          // reset account?
          confirmHasReplacementButton.current.click()
          break
        default:
          // TODO: integrate action to email admin
          alert(
            "Please contact your administrator " + Settings.SUPPORT_EMAIL_ADDR
          )
          break
      }
    }
  }
  async function checkPotentialDuplicates(givenName, familyName) {
    if (
      !forOnboarding &&
      !edit &&
      (givenName.length >= MIN_CHARS_FOR_DUPLICATES ||
        familyName.length >= MIN_CHARS_FOR_DUPLICATES)
    ) {
      const personQuery = {
        pageSize: 1,
        text: Person.fullName({ givenName, familyName })
      }
      try {
        const response = await API.query(GQL_GET_PERSON_COUNT, {
          personQuery
        })
        setError(null)
        setShowSimilarPeopleMessage(response?.personList.totalCount > 0)
      } catch (error) {
        setError(error)
        setShowSimilarPeopleMessage(false)
        jumpToTop()
      }
    } else {
      setError(null)
      setShowSimilarPeopleMessage(false)
    }
  }

  function getNumberOfPositions(values) {
    return (values.position?.uuid ? 1 : 0) + values.additionalPositions?.length
  }
}

export default PersonForm
