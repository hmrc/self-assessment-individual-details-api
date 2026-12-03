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

package api.connectors

import api.config.MockAppConfig
import api.mocks.MockHttpClient
import play.api.http.Status.OK
import uk.gov.hmrc.http.{HttpResponse, StringContextOps}

import scala.concurrent.Future

class CheckAgentClientRelationshipConnectorSpec extends ConnectorSpec {

  private val arn: String  = "TARN1234567"
  private val nino: String = "AA123456A"

  trait Test extends MockHttpClient with MockAppConfig {

    val connector: CheckAgentClientRelationshipConnector = new CheckAgentClientRelationshipConnector(
      http = mockHttpClient,
      appConfig = mockAppConfig
    )

    MockedAppConfig.agentClientRelationshipsBaseUrl.returns(baseUrl)
  }

  "getAgentClientRelationship" should {
    "return the response from the agent client relationships service" in new Test {
      val response: HttpResponse = HttpResponse(OK, "")

      MockedHttpClient
        .get[HttpResponse](
          url = url"$baseUrl/agent/$arn/service/IR-SA/client/ni/$nino",
          config = dummyHeaderCarrierConfig
        )
        .returns(Future.successful(response))

      val result: HttpResponse = await(connector.getAgentClientRelationship(arn, nino))

      result shouldBe response
    }
  }

}
