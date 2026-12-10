import { gqlAllAttachmentFields } from "constants/GraphQLDefinitions"
import Model from "components/Model"
import utils from "utils"
import * as yup from "yup"

export default class Attachment extends Model {
  static resourceName = "Attachment"
  static listName = "attachmentList"
  static getInstanceName = "attachment"
  static relatedObjectType = "attachments"

  static schema = {}

  static yupSchema = yup.object().shape({
    uuid: yup.string().nullable().default(null),
    fileName: yup.string().required().default(""),
    caption: yup.string().required().default(""),
    description: yup.string().default(""),
    isPublic: yup.boolean().default(false),
    mimeType: yup.string().default(""),
    contentLength: yup.number().nullable().default(null),
    attachmentRelatedObjects: yup
      .array()
      .nullable()
      .default([
        {
          relatedObjectType: yup.string().nullable().default(null),
          relatedObjectUuid: yup.string().nullable().default(null)
        }
      ]),
    classification: yup.string().nullable().default(null)
  })

  static autocompleteQuery = gqlAllAttachmentFields

  constructor(props) {
    super(Model.fillObject(props, Attachment.yupSchema))
  }

  iconUrl() {
    const { iconImage } = utils.getAttachmentIconDetails(this)
    return iconImage
  }

  static FILTERED_CLIENT_SIDE_FIELDS = []

  static filterClientSideFields(obj, ...additionalFields) {
    return Model.filterClientSideFields(
      obj,
      ...Attachment.FILTERED_CLIENT_SIDE_FIELDS,
      ...additionalFields
    )
  }

  filterClientSideFields(...additionalFields) {
    return Attachment.filterClientSideFields(this, ...additionalFields)
  }

  toString(displayCallback) {
    if (typeof displayCallback === "function") {
      return displayCallback(this)
    }

    return (
      <span className="d-inline-flex flex-column align-middle">
        {this.classification && (
          <span className="attachment-classification">
            {`[${utils.getConfidentialityLabelForChoice(this.classification)}]`}
          </span>
        )}
        <span className="attachment-caption">
          {this.caption || this.fileName}
        </span>
      </span>
    )
  }
}
