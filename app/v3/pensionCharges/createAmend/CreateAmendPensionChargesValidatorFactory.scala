/*
 * Copyright 2024 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package v3.pensionCharges.createAmend

import api.config.AppConfig
import api.controllers.validators.Validator
import cats.data.Validated.{Invalid, Valid}
import play.api.libs.json.JsValue
import v3.pensionCharges.createAmend.CreateAmendPensionChargesSchema.{Def1, Def2}
import v3.pensionCharges.createAmend.def1.model.Def1_CreateAmendPensionChargesValidator
import v3.pensionCharges.createAmend.def2.model.Def2_CreateAmendPensionChargesValidator
import v3.pensionCharges.createAmend.model.request.CreateAmendPensionChargesRequestData

import javax.inject.Inject

class CreateAmendPensionChargesValidatorFactory @Inject() (implicit appConfig: AppConfig) {

  def validator(nino: String, taxYear: String, body: JsValue): Validator[CreateAmendPensionChargesRequestData] = {
    CreateAmendPensionChargesSchema.schemaFor(taxYear) match {
      case Valid(Def1)     => new Def1_CreateAmendPensionChargesValidator(nino, taxYear, body)
      case Valid(Def2)     => new Def2_CreateAmendPensionChargesValidator(nino, taxYear, body)
      case Invalid(errors) => Validator.returningErrors(errors)
    }
  }

}
