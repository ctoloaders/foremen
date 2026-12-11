@detailed @FOR-QA-AUTO-11 @ui
Feature: Готовность проекта — виджет ReadinessWidget в шапке воркспейса (FOR-05-11)
  Браузерные сценарии виджета готовности в шапке воркспейса: donut, chip-ы областей, панель «что не готово», переход в вкладку, рефетч и стадийный гейт.
  Проект засеян через API; проверяем роутинг вкладки, общий donut и состояние, упорядоченные строки областей с локализованными метками и процентами, переход в целевой таб, пустое состояние без читаемых областей, рефетч после изменения области и стадийный гейт виджета. API-половина FOR-05-11 (гардинг, скоуп, композиция, аудит) остаётся в test-cases.md.

  Background:
    Given the application stack is ready
    # что: Проверяем готовность docker-стека.
    # ожидание: Frontend на :3000 и backend на :8080 доступны.
    And I am logged in as the seeded admin
    # что: Логинимся администратором в браузере.
    # ожидание: Сессия администратора активна, оболочка отрисована.

  # Актуализация 10.12.2026: отдельная вкладка «Готовность» удалена из WORKSPACE_TABS (FOR-05-01
  # доработки), её поверхность живёт в виджете готовности в шапке воркспейса. Сценарии TC-UI-TAB-01/02/04
  # переписаны на виджет: chip на область с локализованной меткой «Область: состояние», клик по
  # неготовой области раскрывает панель «что не готово», пункт панели ведёт в целевую вкладку.

  Scenario: TC-UI-TAB-01 — виджет готовности: donut и chip на каждую область с локализованным состоянием
    TC-UI-TAB-01: на design-стадии виджет показывает общий процент и chip на каждую читаемую область.
    Given a readiness design project exists
    # что: Создаём design-проект (DRAFT) без помещений и команды.
    # ожидание: Проект создан, teardown зарегистрирован.
    When I open the readiness design project workspace
    # что: Открываем воркспейс проекта.
    # ожидание: Воркспейс отрисован.
    Then the readiness widget is shown
    # что: Проверяем виджет готовности в шапке.
    # ожидание: Виджет workspace-readiness-widget виден (donut и процент).
    And the readiness widget shows the chips "rooms, estimate, offer, team, schedule, documents"
    # что: Проверяем набор chip-ов областей.
    # ожидание: По одному chip-у на каждую из шести областей готовности.
    And the readiness chip "rooms" shows a localized state
    # что: Проверяем метку chip-а «Помещения».
    # ожидание: Метка вида «Помещения: Заблокировано» (RU) или «Pomieszczenia: Zablokowane» (PL), без сырых ключей.

  Scenario: TC-UI-TAB-02 — переход в целевую вкладку из панели неготовой области
    TC-UI-TAB-02: клик по неготовому chip-у раскрывает панель «что не готово»; пункт панели ведёт в вкладку области.
    Given a readiness design project exists
    # что: Создаём design-проект.
    # ожидание: Проект создан.
    When I open the readiness design project workspace
    # что: Открываем воркспейс проекта.
    # ожидание: Виджет готовности виден.
    And I open the first outstanding item of the readiness chip "rooms"
    # что: Кликаем chip «Помещения» и первый пункт раскрытой панели.
    # ожидание: Воркспейс переходит на вкладку помещений.
    Then the readiness workspace URL ends with "/rooms"
    # что: Проверяем URL.
    # ожидание: URL оканчивается на /rooms.
    When I open the readiness design project workspace
    # что: Возвращаемся в воркспейс.
    # ожидание: Виджет виден.
    And I open the first outstanding item of the readiness chip "team"
    # что: Кликаем chip «Команда» и первый пункт панели.
    # ожидание: Воркспейс переходит на вкладку команды.
    Then the readiness workspace URL ends with "/team"
    # что: Проверяем URL.
    # ожидание: URL оканчивается на /team.

  Scenario: TC-UI-TAB-04 — chip «Команда» меняет состояние после назначения команды
    TC-UI-TAB-04: после назначения активных прораба и рабочего chip «Команда» переходит из «Заблокировано» в «Готово».
    Given a readiness design project exists
    # что: Создаём design-проект без команды.
    # ожидание: Проект создан.
    When I open the readiness design project workspace
    # что: Открываем воркспейс.
    # ожидание: Виджет виден.
    Then the readiness chip "team" eventually shows state "BLOCKED"
    # что: Читаем состояние chip-а «Команда».
    # ожидание: Заблокировано (нет активного менеджера).
    When I assign an active foreman to the design project
    # что: Через API назначаем активных менеджера, прораба и рабочего (область «Команда» готова при прорабе и рабочем).
    # ожидание: Участники назначены.
    And I open the readiness design project workspace
    # что: Повторно открываем воркспейс (назначение сделано через API, а не в интерфейсе, поэтому кэш виджета не инвалидируется сам).
    # ожидание: Виджет перечитал готовность.
    Then the readiness chip "team" eventually shows state "DONE"
    # что: Читаем состояние chip-а «Команда».
    # ожидание: Готово.

  Scenario: TC-UI-WIDGET-01 — виджет готовности: donut и chip на область
    TC-UI-WIDGET-01: ReadinessWidget показывает donut от общего процента и по chip на читаемую область.
    Given a readiness design project exists
    # что: Готовим design-проект.
    # ожидание: Проект создан.
    When I open the readiness design project workspace
    # что: Открываем воркспейс design-проекта под администратором.
    # ожидание: Виден виджет готовности.
    Then the readiness widget is shown
    # что: Проверяем наличие ReadinessWidget.
    # ожидание: Виден workspace-readiness-widget.
    And the readiness widget shows a chip for the area "rooms"
    # что: Проверяем chip-строку готовности: подписи вида «имя: состояние».
    # ожидание: В строке есть chip «имя: состояние», без сырых ключей.

  Scenario: TC-UI-WIDGET-04 — стадийный гейт виджета на call-site
    TC-UI-WIDGET-04: виджет виден на design-стадии и отсутствует на стадии исполнения (ACTIVE).
    Given a readiness design project exists
    # что: Готовим design-проект.
    # ожидание: Проект создан.
    And a readiness execution project exists
    # что: Готовим проект в статусе ACTIVE (стадия исполнения).
    # ожидание: Проект создан.
    When I open the readiness design project workspace
    # что: Открываем воркспейс design-проекта.
    # ожидание: Воркспейс отрисован.
    Then the readiness widget is shown
    # что: Проверяем наличие виджета на design-стадии.
    # ожидание: ReadinessWidget отрисован.
    When I open the readiness execution project workspace
    # что: Открываем воркспейс ACTIVE-проекта.
    # ожидание: Воркспейс отрисован.
    Then the readiness widget is not shown
    # что: Проверяем отсутствие виджета вне design-стадии.
    # ожидание: ReadinessWidget не отрисован (гейт на call-site ProjectWorkspacePage).
