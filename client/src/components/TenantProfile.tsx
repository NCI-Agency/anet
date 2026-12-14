import { Icon } from "@blueprintjs/core"
import { IconNames } from "@blueprintjs/icons"
import { Alert } from "react-bootstrap"
import Settings from "settings"

// What is in a tenant profile, next to the custom sensitive information
export const TENANT_PROFILE_FIELDS = [
  "emailAddresses",
  "phoneNumber",
  "biography"
]

export const getTenantProfileTitle = (tenantName?: string) =>
  tenantName ? `${tenantName} profile` : "Tenant profile"

interface PublicProfileInfoProps {
  className?: string
}

export const PublicProfileInfo = ({ className }: PublicProfileInfoProps) => (
  <Alert variant="light" className={className}>
    <Icon icon={IconNames.GLOBE} size={14} /> Everyone who uses ANET can see
    this, whatever their tenant.
  </Alert>
)

interface TenantProfileInfoProps {
  tenantName?: string
  className?: string
}

export const TenantProfileInfo = ({
  tenantName,
  className
}: TenantProfileInfoProps) => {
  const limitedFields = TENANT_PROFILE_FIELDS.map(
    fieldName => Settings.fields.person[fieldName]
  )
    .filter(field => field?.authorizationGroupUuids)
    .map(field => field.label?.toLowerCase())
  return (
    <Alert variant="light" className={className}>
      <Icon icon={IconNames.LOCK} size={14} /> Only users of{" "}
      {tenantName ?? "the same tenant"} can see this.
      {limitedFields.length > 0 &&
        ` Of these, only authorized users can see: ${limitedFields.join(", ")}.`}
    </Alert>
  )
}
