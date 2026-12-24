@detailed @FOR-QA-AUTO-08 @signing-methods @ui
Feature: Подписание клиентом всеми методами — UI (FOR-05-08, Round 10, пункт 4)
  Клиент входит в браузер по OTP и подписывает документ каждым методом через диалоги детали документа.
  Документы засеяны через API. Повторяемость: DataGen run-id, teardown.
  Background:
    Given the application stack is ready
    # что: Проверяем готовность docker-стека.
    # ожидание: Frontend и backend доступны.

  Scenario: TC-R10-UI-01 — клиент подписывает сканом через диалог
    Кнопка action-scan → диалог → «Prześlij i podpisz».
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
    And the signing client is signed in to the browser via OTP
    # что: Клиент входит в браузер через /auth/otp (код читаем из otp_tokens).
    # ожидание: Сессия клиента активна.
    When the client opens the seeded document in the browser
    # что: Открываем вкладку подписания и деталь документа.
    # ожидание: Деталь документа отрисована.
    Then the browser shows the "scan" signing action
    # что: Проверяем кнопку подписи сканом.
    # ожидание: action-scan видна.
    When the client signs through the scan dialog in the browser
    # что: Загружаем файл и подтверждаем.
    # ожидание: POST /sign вернул 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the browser shows the "scan" action no longer
    # что: Ждём исчезновения кнопки.
    # ожидание: action-scan скрыта.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-UI-02 — клиент подписывает через Podpis Zaufany
    action-pz-open-gov открывает gov.pl безопасно; action-pz → диалог → «Wyślij podpisany plik».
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
    And the signing client is signed in to the browser via OTP
    # что: Клиент входит в браузер через /auth/otp (код читаем из otp_tokens).
    # ожидание: Сессия клиента активна.
    When the client opens the seeded document in the browser
    # что: Открываем вкладку подписания и деталь документа.
    # ожидание: Деталь документа отрисована.
    Then the browser shows the "pz" signing action
    # что: Проверяем кнопку Podpis Zaufany.
    # ожидание: action-pz видна.
    And the Podpis Zaufany link opens gov.pl in a new tab safely
    # что: Проверяем атрибуты ссылки action-pz-open-gov.
    # ожидание: target=_blank, rel содержит noopener noreferrer.
    When the client signs through the Podpis Zaufany dialog in the browser
    # что: Загружаем подписанный PDF и отправляем.
    # ожидание: POST /sign-pz вернул 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the browser shows the "pz" action no longer
    # что: Ждём исчезновения кнопки.
    # ожидание: action-pz скрыта.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-UI-03 — клиент подписывает парафкой на планшете
    action-tablet → диалог с canvas → «Zapisz parafkę».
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
    And the signing client is signed in to the browser via OTP
    # что: Клиент входит в браузер через /auth/otp (код читаем из otp_tokens).
    # ожидание: Сессия клиента активна.
    When the client opens the seeded document in the browser
    # что: Открываем вкладку подписания и деталь документа.
    # ожидание: Деталь документа отрисована.
    Then the browser shows the "tablet" signing action
    # что: Проверяем кнопку парафки.
    # ожидание: action-tablet видна.
    When the client signs through the tablet dialog in the browser
    # что: Рисуем штрих на canvas и сохраняем.
    # ожидание: POST /sign-tablet вернул 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the browser shows the "tablet" action no longer
    # что: Ждём исчезновения кнопки.
    # ожидание: action-tablet скрыта.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.

  Scenario: TC-R10-UI-04 — клиент сам меняет метод в селекторе и подписывает
    change-method-select: PRINT → парафка → Podpis Zaufany, затем подпись.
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
    And the signing client is signed in to the browser via OTP
    # что: Клиент входит в браузер через /auth/otp (код читаем из otp_tokens).
    # ожидание: Сессия клиента активна.
    When the client opens the seeded document in the browser
    # что: Открываем вкладку подписания и деталь документа.
    # ожидание: Деталь документа отрисована.
    Then the browser shows the "scan" signing action
    # что: Исходный метод PRINT.
    # ожидание: action-scan видна.
    When the client picks the method option 1 in the method selector
    # что: Выбираем «Parafka na tablecie».
    # ожидание: PUT .../method вернул 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the browser shows the "tablet" signing action
    # что: Метод сменён.
    # ожидание: action-tablet видна.
    When the client picks the method option 2 in the method selector
    # что: Выбираем «podpis.gov.pl (Profil Zaufany)».
    # ожидание: PUT .../method вернул 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the browser shows the "pz" signing action
    # что: Метод сменён.
    # ожидание: action-pz видна.
    And the client's pending signature has method "PODPIS_GOV_PL"
    # что: Проверяем метод через API.
    # ожидание: PODPIS_GOV_PL.
    When the client signs through the Podpis Zaufany dialog in the browser
    # что: Подписываем выбранным методом.
    # ожидание: POST /sign-pz вернул 200.
    Then the last signing call returns HTTP 200
    # что: Проверяем код ответа подписания.
    # ожидание: HTTP 200.
    Then the document is SIGNED with every signature signed
    # что: Проверяем итог через API.
    # ожидание: Документ SIGNED, все подписи SIGNED.
