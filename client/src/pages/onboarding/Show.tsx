import {
  gqlAllPersonFields,
  gqlEmailAddressesFields,
  gqlEntityAvatarFields,
  gqlEntityFieldsMap
} from "constants/GraphQLDefinitions"
import { gql } from "@apollo/client"
import { DEFAULT_SEARCH_PROPS, PAGE_PROPS_MIN_HEAD } from "actions"
import API from "api"
import AppContext from "components/AppContext"
import EntityAvatarDisplay from "components/avatar/EntityAvatarDisplay"
import CountryDisplay from "components/CountryDisplay"
import DictionaryField from "components/DictionaryField"
import EmailAddressTable from "components/EmailAddressTable"
import * as FieldHelper from "components/FieldHelper"
import Fieldset from "components/Fieldset"
import Messages from "components/Messages"
import {
  mapPageDispatchersToProps,
  PageDispatchersPropType,
  useBoilerplate,
  usePageTitle
} from "components/Page"
import PhoneNumberTable from "components/PhoneNumberTable"
import { Person } from "models"
import moment from "moment"
import { cloneElement, useContext } from "react"
import { Alert, Col, Container, Row } from "react-bootstrap"
import { legacy_connect as connect } from "react-redux"
import { Link, useLocation } from "react-router"
import Settings from "settings"

const GQL_GET_SELF = gql`
  query {
    me {
      ${gqlAllPersonFields}
      ${gqlEmailAddressesFields}
      ${gqlEntityAvatarFields}
      country {
        ${gqlEntityFieldsMap.Location}
      }
      tenantAccessRequest {
        ${gqlEntityFieldsMap.Tenant}
      }
      tenant {
        ${gqlEntityFieldsMap.Tenant}
      }
    }
  }
`

interface OnboardingShowProps {
  pageDispatchers?: PageDispatchersPropType
}

const OnboardingShow = ({ pageDispatchers }: OnboardingShowProps) => {
  const {
    currentUser: { uuid }
  } = useContext(AppContext)
  const routerLocation = useLocation()
  const stateSuccess = routerLocation.state?.success
  const stateError = routerLocation.state?.error
  const { loading, error, data } = API.useApiQuery(GQL_GET_SELF)
  const { done, result } = useBoilerplate({
    loading,
    error,
    modelName: "User",
    uuid,
    pageProps: PAGE_PROPS_MIN_HEAD,
    searchProps: DEFAULT_SEARCH_PROPS,
    pageDispatchers
  })
  usePageTitle("Your profile")
  if (done) {
    return result
  }
  const person = new Person(data ? data.me : {})
  const availableKeys = Object.keys(data.me)
  const action = (
    <Link to="/onboarding/edit" className="btn btn-primary">
      Edit
    </Link>
  )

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

  const numberOfFieldsUnderAvatar = 1 // person.getNumberOfFieldsInLeftColumn() || 6
  const leftColumnUnderAvatar = orderedFields.slice(
    0,
    numberOfFieldsUnderAvatar
  )
  const rightColumn = orderedFields.slice(numberOfFieldsUnderAvatar)

  return (
    <div>
      <Alert variant="warning">
        {Settings.automaticallyAllowAllNewUsers
          ? "You don't belong to a tenant yet. Edit your profile to choose the tenant you want to join."
          : "Your access to ANET has been requested. Your account is pending approval by an ANET administrator."}
      </Alert>
      <Messages error={stateError} success={stateSuccess} />
      <div className="form-horizontal">
        <Fieldset
          title={`${person.rank} ${Person.fullName(person)}`}
          action={action}
        />
        <Fieldset>
          <Container fluid>
            <Row>
              <Col md={6}>
                <EntityAvatarDisplay defaultAvatar={Person.relatedObjectType} />
                {leftColumnUnderAvatar}
              </Col>
              <Col md={6}>{rightColumn}</Col>
            </Row>
            <Row>
              <Col md={12}>
                <FieldHelper.ReadonlyField
                  field={{ name: "tenantAccessRequest" }}
                  label={Settings.fields.person.tenantAccessRequest?.label}
                  humanValue={person.tenantAccessRequest?.name}
                />
              </Col>
              <Col md={12}>{fullWidthFields}</Col>
            </Row>
          </Container>
        </Fieldset>
      </div>
    </div>
  )

  function orderPersonFields() {
    const mappedNonCustomFields = mapNonCustomFields()
    // map fields that have privileged access check to the condition
    const privilegedAccessedFields = {
      user: {
        accessCond: false
      },
      users: {
        accessCond: false
      }
    }

    return (
      person
        .getShowPageFieldsOrdered()
        // Filter on keys actually retrieved
        .filter(key => availableKeys.includes(key))
        // Then filter if there is privileged accessed fields and its access condition is true
        .filter(key =>
          privilegedAccessedFields[key]
            ? privilegedAccessedFields[key].accessCond
            : true
        )
        // Also filter if somehow there is no field
        .filter(key => mappedNonCustomFields[key])
        // Then map it to components and keys, keys used for React list rendering
        .map(key => [mappedNonCustomFields[key], key])
    )
  }

  function cloneField([el, key], columnWidth) {
    return cloneElement(el, {
      key,
      labelColumnWidth: columnWidth
    })
  }

  function mapNonCustomFields() {
    // map fields that have specific human value
    const humanValuesExceptions = {
      phoneNumber: (
        <PhoneNumberTable
          label={Settings.fields.person.phoneNumber.label}
          phoneNumber={Person.getAllPhoneNumbers(person)}
        />
      ),
      emailAddresses: (
        <EmailAddressTable
          label={Settings.fields.person.emailAddresses.label}
          emailAddresses={
            person.tenantProfile?.emailAddresses ?? person.emailAddresses
          }
        />
      ),
      endOfTourDate:
        person.endOfTourDate &&
        moment(person.endOfTourDate).format(
          Settings.dateFormats.forms.displayShort.date
        ),
      country: (
        <CountryDisplay
          country={person.country}
          obsoleteCountry={person.obsoleteCountry}
          plain
        />
      ),
      status: Person.humanNameOfStatus(person.status)
    }
    return person.getNormalFieldsOrdered().reduce((accum, key) => {
      accum[key] = (
        <DictionaryField
          wrappedComponent={FieldHelper.ReadonlyField}
          dictProps={Settings.fields.person[key]}
          field={{ name: key, value: person[key] }}
          humanValue={humanValuesExceptions[key]}
        />
      )

      return accum
    }, {})
  }
}

export default connect(null, mapPageDispatchersToProps)(OnboardingShow)
