import { gql } from "@apollo/client"
import { Icon } from "@blueprintjs/core"
import { IconNames } from "@blueprintjs/icons"
import API from "api"
import AdvancedMultiSelect from "components/advancedSelectWidget/AdvancedMultiSelect"
import {
  OrganizationOverlayRow,
  PersonSimpleOverlayRow
} from "components/advancedSelectWidget/AdvancedSelectOverlayRow"
import AdvancedSingleSelect from "components/advancedSelectWidget/AdvancedSingleSelect"
import AppContext from "components/AppContext"
import DictionaryField from "components/DictionaryField"
import * as FieldHelper from "components/FieldHelper"
import {
  getFormGroupValidationState,
  getHelpBlock
} from "components/FieldHelper"
import Fieldset from "components/Fieldset"
import { MessagesWithConflict } from "components/Messages"
import Model from "components/Model"
import MovePersonToTenantModal from "components/MovePersonToTenantModal"
import NavigationWarning from "components/NavigationWarning"
import NoPaginationPersonTable from "components/NoPaginationPersonTable"
import ObjectHistory from "components/ObjectHistory"
import { jumpToTop } from "components/Page"
import RemoveButton from "components/RemoveButton"
import { FastField, Field, FieldArray, Form, Formik } from "formik"
import { Organization, Person, Tenant } from "models"
import { useContext, useMemo, useState } from "react"
import { Button } from "react-bootstrap"
import { useNavigate } from "react-router"
import ORGANIZATIONS_ICON from "resources/organizations.png"
import PEOPLE_ICON from "resources/people.png"
import Settings from "settings"
import utils from "utils"

const GQL_CREATE_TENANT = gql`
  mutation ($tenant: TenantInput!) {
    createTenant(tenant: $tenant) {
      uuid
    }
  }
`
const GQL_UPDATE_TENANT = gql`
  mutation ($tenant: TenantInput!, $force: Boolean) {
    updateTenant(tenant: $tenant, force: $force)
  }
`

interface EmailAddressInputTableProps {
  emailAddresses: any[]
}

const EmailAddressInputTable = ({
  emailAddresses
}: EmailAddressInputTableProps) => (
  <FieldArray name="emailAddresses">
    {({ form, push, remove }) => (
      <>
        {emailAddresses?.map((ea, i) => {
          const fieldName = `emailAddresses.${i}`
          const { className } = getFormGroupValidationState(
            fieldName,
            form,
            "form-control"
          )
          return (
            <div key={i} className="input-group">
              <Field className={className} name={fieldName} value={ea} />
              <RemoveButton
                id={`remove-${fieldName}`}
                title="Remove email address"
                onClick={() => remove(i)}
              />
              {getHelpBlock(fieldName, form)}
            </div>
          )
        })}
        <Button
          id="add-emailAddresses"
          title="Add email address"
          variant="secondary"
          onClick={() => push("")}
        >
          <Icon icon={IconNames.ADD} />
        </Button>
      </>
    )}
  </FieldArray>
)

interface TenantFormProps {
  initialValues: Tenant
  title?: string
  edit?: boolean
}

const TenantForm = ({
  edit = false,
  title = "",
  initialValues
}: TenantFormProps) => {
  const navigate = useNavigate()
  const { currentUser, loadAppData } = useContext(AppContext)
  const [error, setError] = useState(null)
  // A member of another tenant that a platform administrator is adding (TP-50)
  const [personToMove, setPersonToMove] = useState(null)
  const canMovePeople = edit && currentUser?.isPlatformAdmin()
  const statusButtons = [
    {
      id: "statusActiveButton",
      value: Model.STATUS.ACTIVE,
      label: "Active"
    },
    {
      id: "statusInactiveButton",
      value: Model.STATUS.INACTIVE,
      label: "Inactive"
    }
  ]
  const commonQueryVars = {
    pendingVerification: false,
    isUser: true
  }
  let peopleFilters = {
    noTenantPersons: {
      label: "Without tenant",
      queryVars: {
        ...commonQueryVars,
        hasTenant: false
      }
    }
  }
  if (currentUser?.isPlatformAdmin()) {
    if (edit) {
      peopleFilters = {
        ...peopleFilters,
        currentTenantPersons: {
          label: "Within current tenant",
          queryVars: {
            ...commonQueryVars,
            tenantUuid: initialValues?.uuid
          }
        }
      }
    }
    peopleFilters = {
      ...peopleFilters,
      allPersons: {
        label: "All",
        queryVars: {
          ...commonQueryVars
        }
      }
    }
  } else {
    peopleFilters = {
      ...peopleFilters,
      myTenantPersons: {
        label: "Within my tenant",
        queryVars: {
          ...commonQueryVars,
          tenantUuid: currentUser?.tenant?.uuid
        }
      }
    }
  }

  const normalizedInitialValues = useMemo(
    () => new Tenant(initialValues),
    [initialValues]
  )

  return (
    <Formik
      enableReinitialize
      onSubmit={onSubmit}
      validationSchema={Tenant.yupSchema}
      initialValues={normalizedInitialValues}
    >
      {({
        isSubmitting,
        dirty,
        setFieldValue,
        setFieldTouched,
        values,
        resetForm,
        setSubmitting,
        submitForm
      }) => {
        const action = (
          <>
            <Button
              key="submit"
              variant="primary"
              onClick={submitForm}
              disabled={isSubmitting}
            >
              Save Tenant
            </Button>
            {edit && <ObjectHistory objectUuid={values.uuid} />}
          </>
        )
        return (
          <div>
            <NavigationWarning isBlocking={dirty && !isSubmitting} />
            <MessagesWithConflict
              error={error}
              objectType="Tenant"
              onCancel={onCancel}
              onConfirm={() => {
                resetForm({ values, isSubmitting: true })
                onSubmit(values, { resetForm, setSubmitting }, true)
              }}
            />
            <Form className="form-horizontal" method="post">
              <Fieldset title={title} action={action} />
              <Fieldset>
                <DictionaryField
                  wrappedComponent={FastField}
                  dictProps={Settings.fields.tenant.name}
                  name="name"
                  component={FieldHelper.InputField}
                />

                <DictionaryField
                  wrappedComponent={FastField}
                  dictProps={Settings.fields.tenant.status}
                  name="status"
                  component={FieldHelper.RadioButtonToggleGroupField}
                  buttons={statusButtons}
                  onChange={value => setFieldValue("status", value)}
                />

                <DictionaryField
                  wrappedComponent={FastField}
                  as="div"
                  dictProps={Settings.fields.tenant.emailAddresses}
                  component={FieldHelper.SpecialField}
                  onChange={value => setFieldValue("emailAddresses", value)}
                  widget={
                    <EmailAddressInputTable
                      emailAddresses={values.emailAddresses}
                    />
                  }
                />

                <DictionaryField
                  wrappedComponent={Field}
                  dictProps={Settings.fields.tenant.defaultApprovalOrganization}
                  name="defaultApprovalOrganization"
                  component={FieldHelper.SpecialField}
                  onChange={value => {
                    // validation will be done by setFieldValue
                    setFieldTouched("defaultApprovalOrganization", true, false) // onBlur doesn't work when selecting an option
                    setFieldValue("defaultApprovalOrganization", value)
                  }}
                  widget={
                    <AdvancedSingleSelect
                      fieldName="defaultApprovalOrganization"
                      placeholder={
                        Settings.fields.tenant.defaultApprovalOrganization
                          ?.placeholder
                      }
                      value={values.defaultApprovalOrganization}
                      overlayColumns={["Name"]}
                      overlayRenderRow={OrganizationOverlayRow}
                      filterDefs={{
                        allOrganizations: {
                          label: "All organizations"
                        }
                      }}
                      objectType={Organization}
                      fields={Organization.autocompleteQuery}
                      valueKey="shortName"
                      addon={ORGANIZATIONS_ICON}
                    />
                  }
                />

                {edit && (
                  <Field
                    name="accessRequests"
                    label="Access requests"
                    component={FieldHelper.SpecialField}
                    onChange={() => {}}
                    widget={
                      <NoPaginationPersonTable
                        id="tenants-accessRequests"
                        people={values.accessRequests}
                        noPeopleMessage={
                          <div style={{ paddingTop: 9 }}>
                            No pending access requests
                          </div>
                        }
                        showAccessActions
                        onAccessChanged={(person, allow) => {
                          const updatedAccessRequests =
                            values.accessRequests.filter(
                              ar => ar.uuid !== person.uuid
                            )
                          if (
                            allow &&
                            !values.members?.some(m => m.uuid === person.uuid)
                          ) {
                            setFieldTouched("members", true, false)
                            setFieldValue(
                              "members",
                              [person, ...values.members],
                              true
                            )
                          }
                          setFieldTouched("accessRequests", true, false)
                          setFieldValue(
                            "accessRequests",
                            updatedAccessRequests,
                            true
                          )
                        }}
                      />
                    }
                  />
                )}

                <Field
                  name="members"
                  label="Members"
                  component={FieldHelper.SpecialField}
                  onChange={value => {
                    // TP-50: a platform administrator moves a member of another tenant here,
                    // after seeing what happens to their attachments; that is not a form change
                    const fromOtherTenant =
                      canMovePeople &&
                      value.find(
                        p =>
                          !values.members?.some(m => m.uuid === p.uuid) &&
                          p.tenant?.uuid &&
                          p.tenant.uuid !== values.uuid
                      )
                    if (fromOtherTenant) {
                      setPersonToMove(fromOtherTenant)
                      return
                    }
                    // validation will be done by setFieldValue
                    setFieldTouched("members", true, false) // onBlur doesn't work when selecting an option
                    setFieldValue("members", value, true)
                  }}
                  widget={
                    <AdvancedMultiSelect
                      fieldName="members"
                      placeholder="Search for people…"
                      value={values.members}
                      renderSelected={
                        <NoPaginationPersonTable
                          id="tenants-members"
                          people={values.members}
                          showDelete
                        />
                      }
                      overlayColumns={["Name"]}
                      overlayRenderRow={PersonSimpleOverlayRow}
                      filterDefs={peopleFilters}
                      objectType={Person}
                      fields={Person.autocompleteQuery}
                      addon={PEOPLE_ICON}
                    />
                  }
                />
              </Fieldset>
              {canMovePeople && (
                <MovePersonToTenantModal
                  person={personToMove}
                  currentTenantUuid={personToMove?.tenant?.uuid}
                  tenant={values}
                  showModal={!!personToMove}
                  onCancel={() => setPersonToMove(null)}
                  onSuccess={() => {
                    // They are a member now; keep them when the tenant is saved
                    setFieldTouched("members", true, false)
                    setFieldValue(
                      "members",
                      [personToMove, ...values.members],
                      true
                    )
                    setPersonToMove(null)
                  }}
                />
              )}

              <div className="submit-buttons">
                <div>
                  <Button onClick={onCancel} variant="outline-secondary">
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
                    Save Tenant
                  </Button>
                </div>
              </div>
            </Form>
          </div>
        )
      }}
    </Formik>
  )

  function onCancel() {
    navigate(-1)
  }

  function onSubmit(values, form, force) {
    return save(values, form, force)
      .then(response => onSubmitSuccess(response, values, form))
      .catch(error => {
        setError(error)
        form.setSubmitting(false)
        jumpToTop()
      })
  }

  async function onSubmitSuccess(response, values, form) {
    const operation = edit ? "updateTenant" : "createTenant"
    const tenant = new Tenant({
      uuid: response[operation].uuid
        ? response[operation].uuid
        : initialValues.uuid
    })
    // reset the form to latest values
    // to avoid unsaved changes prompt if it somehow becomes dirty
    form.resetForm({ values, isSubmitting: true })
    await loadAppData()
    if (!edit) {
      navigate(Tenant.pathForEdit(tenant), { replace: true })
    }
    navigate(Tenant.pathFor(tenant), {
      state: { success: "Tenant saved" }
    })
  }

  function save(values, form, force) {
    const tenant = Tenant.filterClientSideFields(values)
    tenant.members = tenant.members.map(m => Person.filterClientSideFields(m))
    tenant.defaultApprovalOrganization = utils.getReference(
      tenant.defaultApprovalOrganization
    )
    return API.mutation(edit ? GQL_UPDATE_TENANT : GQL_CREATE_TENANT, {
      tenant,
      force
    })
  }
}

export default TenantForm
