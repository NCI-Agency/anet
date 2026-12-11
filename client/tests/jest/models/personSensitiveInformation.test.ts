import { jest } from "@jest/globals"
import Model from "components/Model"
import { Person } from "models"

const protectedField = { authorizationGroupUuids: ["community"] }

describe("custom sensitive information need-to-know", () => {
  it("does not grant protected access based on administrator status", () => {
    expect(
      Model.isAuthorized({ isPlatformAdmin: () => true }, protectedField)
    ).toBe(false)
  })

  it("allows unprotected fields and protection community members", () => {
    expect(Model.isAuthorized({}, {})).toBe(true)
    expect(
      Model.isAuthorized(
        { authorizationGroups: [{ uuid: "community" }] },
        protectedField
      )
    ).toBe(true)
  })

  it("does not treat an empty protection community list as unprotected", () => {
    expect(Model.isAuthorized({}, { authorizationGroupUuids: [] })).toBe(false)
  })

  it("does not grant access based on counterpart status", () => {
    const counterpart = {
      position: { associatedPositions: [{ uuid: "counterpart" }] }
    }
    expect(
      Person.isAuthorized(counterpart, protectedField, "politicalPosition", {
        position: { uuid: "counterpart" }
      })
    ).toBe(false)
  })

  it("keeps server-authorized values editable for their recorded authors", () => {
    const person = {
      customSensitiveInformation: [{ customFieldName: "politicalPosition" }]
    }
    expect(
      Person.getAuthorizedSensitiveFields(
        {},
        { politicalPosition: protectedField, birthday: protectedField },
        person
      )
    ).toEqual({ politicalPosition: protectedField })
  })

  it("omits protected fields the server withheld from show and print views", () => {
    const person = new Person({
      customSensitiveInformation: [{ customFieldName: "birthday" }]
    })
    jest
      .spyOn(person, "getShowPageFieldsOrdered")
      .mockReturnValue(["birthday", "politicalPosition"])
    expect(Object.keys(person.getSensitiveFieldsOrderedAsObject())).toEqual([
      "birthday"
    ])
  })
})
