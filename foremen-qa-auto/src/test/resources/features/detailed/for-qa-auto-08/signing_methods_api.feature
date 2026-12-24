@detailed @FOR-QA-AUTO-08 @signing-methods @api
Feature: Подписание клиентом всеми методами — API (FOR-05-08, Round 10, пункт 4)
  Клиент подписывает документ каждым доступным методом (скан PRINT, Podpis Zaufany, парафка на планшете)
  и меняет метод своей подписи сам. Повторяемость: DataGen run-id в названиях, teardown (проект, клиент, документ).
  Background:
    Given the application stack is ready
    # что: Проверяем готовность docker-стека.
    # ожидание: Frontend :3000 и backend :8080 доступны.

  Scenario: TC-R10-API-01 — клиент подписывает сканом (PRINT)
    Подпись по методу PRINT через загрузку скана.
    Given a project with a signing client and a room exists
    # что: Создаём через API проект с клиентом (уникальные данные на каждый прогон, teardown зарегистрирован).
    # ожидание: Проект и клиент созданы.
    And a draft signable document exists
    # что: Засеиваем черновик документа через API.
    # ожидание: Документ в статусе DRAFT.
    When signatures are requested from the client with method "PRINT"
    # что: Администратор запрашивает подпись клиента по роли CLIENT методом PRINT.
    # ожидание: Запрос принят (HTTP 2xx).
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа запроса подписей.
    # ожидание: HTTP 200.
    And the document status is "PENDING_SIGNATURES"
    # что: Проверяем статус документа.
    # ожидание: Документ PENDING_SIGNATURES.
    When the client signs via scan upload
    # что: Клиент входит по OTP и загружает скан POST /sign.
    # ожидание: Подпись принята.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-API-02 — клиент подписывает через Podpis Zaufany (sign-pz)
    Подпись по методу PODPIS_GOV_PL: клиент загружает PDF, подписанный на gov.pl.
    Given a project with a signing client and a room exists
    # что: Создаём через API проект с клиентом (уникальные данные на каждый прогон, teardown зарегистрирован).
    # ожидание: Проект и клиент созданы.
    And a draft signable document exists
    # что: Засеиваем черновик документа через API.
    # ожидание: Документ в статусе DRAFT.
    When signatures are requested from the client with method "PODPIS_GOV_PL"
    # что: Администратор запрашивает подпись клиента по роли CLIENT методом PODPIS_GOV_PL.
    # ожидание: Запрос принят (HTTP 2xx).
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа запроса подписей.
    # ожидание: HTTP 200.
    And the document status is "PENDING_SIGNATURES"
    # что: Проверяем статус документа.
    # ожидание: Документ PENDING_SIGNATURES.
    When the client signs via Podpis Zaufany upload
    # что: Клиент входит по OTP и загружает подписанный PDF POST /sign-pz.
    # ожидание: Подпись принята.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-API-03 — клиент подписывает парафкой на планшете
    Подпись по методу TABLET_INITIALS.
    Given a project with a signing client and a room exists
    # что: Создаём через API проект с клиентом (уникальные данные на каждый прогон, teardown зарегистрирован).
    # ожидание: Проект и клиент созданы.
    And a draft signable document exists
    # что: Засеиваем черновик документа через API.
    # ожидание: Документ в статусе DRAFT.
    When signatures are requested from the client with method "TABLET_INITIALS"
    # что: Администратор запрашивает подпись клиента по роли CLIENT методом TABLET_INITIALS.
    # ожидание: Запрос принят (HTTP 2xx).
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа запроса подписей.
    # ожидание: HTTP 200.
    And the document status is "PENDING_SIGNATURES"
    # что: Проверяем статус документа.
    # ожидание: Документ PENDING_SIGNATURES.
    When the client signs via tablet initials
    # что: Клиент входит по OTP и отправляет изображение парафки POST /sign-tablet.
    # ожидание: Подпись принята.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-API-04 — клиент сам меняет метод подписи и подписывает
    Клиент последовательно меняет метод PRINT → TABLET_INITIALS → PODPIS_GOV_PL (PUT .../signatures/{id}/method) и подписывает.
    Given a project with a signing client and a room exists
    # что: Создаём через API проект с клиентом (уникальные данные на каждый прогон, teardown зарегистрирован).
    # ожидание: Проект и клиент созданы.
    And a draft signable document exists
    # что: Засеиваем черновик документа через API.
    # ожидание: Документ в статусе DRAFT.
    When signatures are requested from the client with method "PRINT"
    # что: Администратор запрашивает подпись клиента по роли CLIENT методом PRINT.
    # ожидание: Запрос принят (HTTP 2xx).
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа запроса подписей.
    # ожидание: HTTP 200.
    And the document status is "PENDING_SIGNATURES"
    # что: Проверяем статус документа.
    # ожидание: Документ PENDING_SIGNATURES.
    When the client changes own signature method to "TABLET_INITIALS"
    # что: Клиент меняет метод своей подписи на парафку.
    # ожидание: HTTP 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    And the client's pending signature has method "TABLET_INITIALS"
    # что: Читаем подпись из документа.
    # ожидание: Метод TABLET_INITIALS.
    When the client changes own signature method to "PODPIS_GOV_PL"
    # что: Клиент меняет метод на Podpis Zaufany.
    # ожидание: HTTP 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    And the client's pending signature has method "PODPIS_GOV_PL"
    # что: Читаем подпись из документа.
    # ожидание: Метод PODPIS_GOV_PL.
    And the document status is "PENDING_SIGNATURES"
    # что: Смена метода не меняет статус документа.
    # ожидание: PENDING_SIGNATURES.
    When the client signs via Podpis Zaufany upload
    # что: Клиент подписывает уже выбранным методом.
    # ожидание: Подпись принята.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-API-05 — подписант назначен только по роли; клиент не может менять состав подписантов
    Подпись назначена по роли CLIENT (signer_user_id = null). PUT /signers для клиента запрещён, но подписать он может.
    Given a project with a signing client and a room exists
    # что: Создаём через API проект с клиентом (уникальные данные на каждый прогон, teardown зарегистрирован).
    # ожидание: Проект и клиент созданы.
    And a draft signable document exists
    # что: Засеиваем черновик документа через API.
    # ожидание: Документ в статусе DRAFT.
    When signatures are requested from the client with method "PRINT"
    # что: Администратор запрашивает подпись клиента по роли CLIENT методом PRINT.
    # ожидание: Запрос принят (HTTP 2xx).
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа запроса подписей.
    # ожидание: HTTP 200.
    And the document status is "PENDING_SIGNATURES"
    # что: Проверяем статус документа.
    # ожидание: Документ PENDING_SIGNATURES.
    And the client's pending signature is assigned by role only
    # что: Читаем назначенную подпись.
    # ожидание: signer_user_id = null, signer_role = CLIENT.
    When the client attempts to edit the signer set
    # что: Клиент вызывает PUT /signers (удаление своей подписи).
    # ожидание: Запрос отклонён.
    Then the last signing call returns HTTP 403
    # что: Проверяем код ответа.
    # ожидание: HTTP 403.
    And the document status is "PENDING_SIGNATURES"
    # что: Состав подписантов не изменился.
    # ожидание: PENDING_SIGNATURES.
    When the client signs via scan upload
    # что: Клиент, назначенный только по роли, подписывает сканом.
    # ожидание: Подпись принята.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.
