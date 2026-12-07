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

package v3.pensionCharges.retrieve

import api.models.domain.{TaxYear, TaxYearPropertyCheckSupport}
import api.models.errors.{RuleTaxYearNotSupportedError, RuleTaxYearRangeInvalidError, TaxYearFormatError}
import api.utils.UnitSpec
import cats.data.Validated.{Invalid, Valid}
import org.scalatestplus.scalacheck.ScalaCheckDrivenPropertyChecks

class RetrievePensionChargesSchemaSpec extends UnitSpec with ScalaCheckDrivenPropertyChecks with TaxYearPropertyCheckSupport {

  "RetrievePensionChargesSchema.schemaFor" should {
    "return Def1 when no tax year is supplied" in {
      RetrievePensionChargesSchema.schemaFor(None) shouldBe
        Valid(RetrievePensionChargesSchema.Def1)
    }

    "return Def1 for 2021-22" in {
      RetrievePensionChargesSchema.schemaFor(Some("2021-22")) shouldBe
        Valid(RetrievePensionChargesSchema.Def1)
    }

    "return Def1 for 2023-24" in {
      RetrievePensionChargesSchema.schemaFor(Some("2023-24")) shouldBe
        Valid(RetrievePensionChargesSchema.Def1)
    }

    "return Def2 for 2024-25" in {
      RetrievePensionChargesSchema.schemaFor(Some("2024-25")) shouldBe
        Valid(RetrievePensionChargesSchema.Def2)
    }

    "return Def2 for 2025-26 onwards" in {
      forTaxYearsFrom(TaxYear.fromMtd("2025-26")) { taxYear =>
        RetrievePensionChargesSchema.schemaFor(Some(taxYear.asMtd)) shouldBe
          Valid(RetrievePensionChargesSchema.Def2)
      }
    }

    "return TaxYearFormatError for an incorrectly formatted tax year" in {
      RetrievePensionChargesSchema.schemaFor(Some("202122")) shouldBe
        Invalid(Seq(TaxYearFormatError))
    }

    "return RuleTaxYearRangeInvalidError for an invalid tax-year range" in {
      RetrievePensionChargesSchema.schemaFor(Some("2020-22")) shouldBe
        Invalid(Seq(RuleTaxYearRangeInvalidError))
    }

    "return RuleTaxYearNotSupportedError below the minimum" in {
      RetrievePensionChargesSchema.schemaFor(Some("2020-21")) shouldBe
        Invalid(Seq(RuleTaxYearNotSupportedError))
    }
  }

}
