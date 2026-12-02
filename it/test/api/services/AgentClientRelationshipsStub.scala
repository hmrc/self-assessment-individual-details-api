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

package api.services

import api.support.WireMockMethods
import com.github.tomakehurst.wiremock.stubbing.StubMapping
import play.api.http.Status.{NOT_FOUND, OK}

object AgentClientRelationshipsStub extends WireMockMethods {

  private def agentClientRelationshipsUrl(nino: String): String = s"/agent/1234567890/service/IR-SA/client/ni/$nino"

  def relationshipExists(nino: String): StubMapping =
    when(method = GET, uri = agentClientRelationshipsUrl(nino)).thenReturn(status = OK)

  def relationshipNotFound(nino: String): StubMapping =
    when(method = GET, uri = agentClientRelationshipsUrl(nino)).thenReturn(status = NOT_FOUND)

}
