/*
 * Copyright 2026 HM Revenue & Customs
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

import api.config.MockAppConfig
import api.models.errors.{RuleTaxYearNotSupportedError, RuleTaxYearRangeInvalidError, TaxYearFormatError}
import api.utils.UnitSpec
import cats.data.Validated.{Invalid, Valid}

class CreateAmendPensionChargesSchemaSpec extends UnitSpec with MockAppConfig {

  "CreateAmendPensionChargesSchema.schemaFor" should {
    "return Def1 for 2023-24" in {
      CreateAmendPensionChargesSchema.schemaFor("2023-24") shouldBe Valid(CreateAmendPensionChargesSchema.Def1)
    }

    "return Def2 for 2024-25" in {
      CreateAmendPensionChargesSchema.schemaFor("2024-25") shouldBe Valid(CreateAmendPensionChargesSchema.Def2)
    }

    "return TaxYearFormatError for an invalid format" in {
      CreateAmendPensionChargesSchema.schemaFor("2000") shouldBe Invalid(Seq(TaxYearFormatError))
    }

    "return RuleTaxYearRangeInvalidError for an invalid range" in {
      CreateAmendPensionChargesSchema.schemaFor("2021-24") shouldBe Invalid(Seq(RuleTaxYearRangeInvalidError))
    }

    "return RuleTaxYearNotSupportedError below the minimum" in {
      CreateAmendPensionChargesSchema.schemaFor("2020-21") shouldBe Invalid(Seq(RuleTaxYearNotSupportedError))
    }
  }

}
