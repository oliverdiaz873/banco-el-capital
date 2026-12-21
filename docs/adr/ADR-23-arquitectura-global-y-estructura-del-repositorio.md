# ADR-23: Arquitectura global y estructura del repositorio

## Status

Accepted — formally approved by human review. This ADR adopts decisions D1–D9 only. The explicitly listed pending decisions remain undecided and require their own approval process. Acceptance does not implicitly accept ADR-10 or ADR-14, nor approve frontend technology, authentication, infrastructure, or deployment choices.

## Context

Banco El Capital es hoy un monolito modular único: un módulo Maven en la raíz (`pom.xml`, `mvnw`, `src/`), Spring Boot 3.5.16 / Java 21, PostgreSQL 16, Flyway V1–V13, 19 operaciones REST bajo `/api/v1`, límites entre módulos (`identity`, `customers`, `accounts`, `financialops`, `beneficiaries`, `audit`, `app`) enforced por ArchUnit, CI en GitHub Actions (H2 + gate PostgreSQL con guarda de cero omitidos) y documentación en `docs/` con 23 ADR incluido este borrador. No existe frontend, ni dashboard administrativo, ni artefactos de infraestructura/despliegue, ni especificación OpenAPI publicada: los DTOs viven solo como clases Java en los paquetes `web/` de cada feature.

El sistema va a crecer hacia una banca web de cliente y un dashboard administrativo, empezando por **banca personal** y creciendo funcionalmente de forma gradual. Sin una estructura de repositorio decidida antes de crear la primera aplicación frontend, el crecimiento tenderá a: duplicar contratos DTO a mano en cada superficie, acoplar el frontend a detalles internos del backend, mezclar superficies de cliente y empleado en una sola aplicación, organizar el frontend por capas técnicas genéricas ajenas al negocio, acoplar features entre sí importando sus internos y a decisiones de infraestructura tomadas de facto por el primer scaffolding. Este ADR fija la organización global, los límites entre aplicaciones y la arquitectura interna por features de las aplicaciones frontend, difiriendo deliberadamente toda elección tecnológica concreta.

Compatibilidad: ADR-01 está **Accepted** (con su adenda incorporada) y gobierna los boundaries del monolito modular; ADR-17 (Accepted) gobierna el empaquetado interno del backend y no se modifica. ADR-10 (dirección REST versionada con contratos explícitos, errores seguros, idempotencia y correlación) y ADR-14 (madurar el monolito primero; extraer solo con evidencia) permanecen **Proposed** y se citan solo como dirección propuesta; aceptar este ADR no acepta implícitamente ADR-10 ni ADR-14 (ver «Decisiones pendientes»).

## Decisiones propuestas

### D1. Monorepo simple, un solo repositorio

El sistema completo (backend, frontend de cliente, dashboard administrativo, infraestructura futura y documentación) vivirá en **este único repositorio**. No se adopta herramienta de orquestación de monorepo (Nx, Turborepo ni equivalentes) en esta etapa: la estructura de carpetas y las convenciones de cada aplicación bastan hasta que exista evidencia de coste (tiempos de CI/build) que justifique tooling. Cada aplicación conserva su propio sistema de build: Maven para el backend; el que se decida para los frontend (decisión pendiente, ver más abajo), sin mezclarlos.

### D2. Separación futura en tres aplicaciones: `apps/web`, `apps/admin`, backend

- **`apps/web`** — banca personal del cliente: cuentas, historial, depósitos, retiros, transferencias (directas y por beneficiario), beneficiarios. Es la **primera etapa** de crecimiento frontend.
- **`apps/admin`** — dashboard de empleado: alta de clientes/cuentas, transiciones de cuenta, consultas operativas. Es una **aplicación separada** de `web` — distinta audiencia, distinta autorización (rol empleado) y distinta superficie de ataque —, no rutas ocultas dentro de la app de cliente. Se crea cuando su funcionalidad pueda apoyarse en identidad real y en los endpoints que se aprueben; no por adelantado.
- **Backend** — el monolito modular actual, consumido solo vía su API REST.

Ninguna aplicación frontend accede a la base de datos ni a paquetes `internal/`/`web/` del backend; el único acoplamiento permitido es el contrato REST versionado (D6).

### D3. El backend permanece temporalmente en la raíz

Se mantiene la disposición actual (`pom.xml`, `mvnw`, `src/main/java/com/bancoelcapital/...`) **sin mover el backend a `apps/api/`**. Motivos: mover el módulo Maven hoy es churn con coste (rutas de CI, historial, futuros conflictos) y beneficio cero hasta que exista al menos una aplicación frontend consolidada; el valor de `apps/api/` es organizativo y puede adoptarse después con el mismo nombre final. La reubicación física, si se decide, requerirá su propio ADR con evidencia (p. ej. número de aplicaciones ya en `apps/`, fricción de navegación/CI medida) y un procedimiento que preserve historia (move en un solo commit mecánico).

### D4. Responsabilidades y límites entre aplicaciones

| Superficie | Es responsable de | Explícitamente no hace |
|---|---|---|
| `apps/web` | Experiencia del cliente: lectura de cuentas/movimientos, flujos de depósito, retiro, transferencia y beneficiarios, UX de confirmación/rechazo/desconocido apoyada en los endpoints de recuperación existentes | Gestionar otros clientes; invocar funciones de empleado; almacenar reglas de autorización financieras |
| `apps/admin` | Experiencia del empleado: alta de clientes/cuentas y transiciones cuando la autorización real lo permita; consulta operativa | Mover dinero en nombre de clientes más allá de lo que la API autorice al rol empleado; compartir sesión/autorización con `web` |
| Backend (monolito) | Toda regla financiera, autorización, persistencia e idempotencia (módulos actuales, sin cambios por este ADR) | Servir HTML de las aplicaciones; conocer conceptos de UI |
| CI raíz (`.github/workflows`) | Verificar cada aplicación con su propio sistema de build; el backend conserva su gate PostgreSQL 0-skipped | Sustituir evidencia local por entorno |

### D5. Arquitectura por features en `apps/web` y `apps/admin`

Cada aplicación frontend se organiza **por capacidades funcionales del negocio**, no por capas técnicas genéricas. Concretamente:

```
apps/<web|admin>/
├── app/          ← shell y composición: arranque, enrutado, layout, proveedores globales.
│                    Compone features entre sí; no contiene lógica de negocio.
├── features/
│   ├── <capacidad>/            ← una carpeta por capacidad funcional (ver tabla)
│   │   ├── <interfaz pública>  ← único punto de entrada hacia fuera del feature
│   │   └── internal/           ← implementación privada: UI propia, estado y acceso
│   │                             a la API de esa capacidad. Nadie fuera lo importa.
│   └── …
└── shared/       ← SOLO código transversal sin negocio, dentro de esta app:
    ├── ui/       ← componentes visuales agnósticos al dominio
    ├── api/      ← acceso HTTP al contrato (errores seguros, correlación,
                    claves de idempotencia) — las reglas son del backend
    └── lib/      ← utilidades técnicas sin reglas bancarias
```

**Capacidades previstas** (se crean gradualmente, al ocuparse la etapa correspondiente; no todas nacen el primer día):

| App | Features (en orden de crecimiento previsto) |
|---|---|
| `apps/web` | `cuentas`, `movimientos` → `depositos`, `retiros` → `beneficiarios`, `transferencias` (la de beneficiario consume `beneficiarios` solo vía su interfaz pública). Una capacidad transversal de **identidad/sesión** queda prevista pero no se crea hasta el ADR de autenticación. |
| `apps/admin` | `clientes`, `cuentas` (gestión/transiciones), `consultas` (movimientos y evidencia operativa). Solo cuando identidad real y endpoints necesarios estén aprobados. |

**Reglas de encapsulamiento y comunicación:**

- **F1.** Cada feature expone una **única interfaz pública**. Todo lo demás es `internal/` y privado por convención reforzada por la verificación de cada app cuando se elija stack (lint/tests de límites, mecanismo a definir por el futuro ADR de tecnología frontend).
- **F2.** **Prohibido** que un feature importe el `internal/` de otro feature, directa o indirectamente. La comunicación entre features ocurre solo a través de la **interfaz pública del feature propietario** del dato o comportamiento.
- **F3.** Cuando una capacidad necesita orquestar otra (p. ej. `transferencias` necesita elegir un beneficiario guardado), consume la interfaz pública de `beneficiarios`, nunca su estado ni su UI interna; la composición visible entre pantallas la hace `app/`.
- **F4.** **Sin ciclos** entre features: si dos features se necesitaran mutuamente, el diseño está mal planteado y debe revisarse (extraer el contrato compartido hacia arriba, con justificación, no crear atajos).
- **F5.** `shared/` contiene únicamente código **sin reglas de negocio ni conocimiento de features**: utilidades técnicas, componentes visuales agnósticos y el acceso HTTP al contrato. Ninguna regla bancaria (montos, estados, autorización) vive en `shared/` ni en `app/`; viven en el backend y, del lado cliente, solo como presentación de lo que la API devuelve.
- **F6.** Código compartido **entre aplicaciones** no nace dentro de `apps/` por duplicación silenciosa ni por anticipación: sigue el criterio D7 (nace `packages/` solo con segundo consumidor real y duplicación comprobable). Que `web` y `admin` tengan features con el mismo **nombre** (p. ej. `cuentas`) no implica compartir su implementación: son capacidades distintas para audiencias distintas.
- **F7. Coherencia sin isomorfismo con el backend.** Los nombres de capacidad coinciden conceptualmente con el dominio del monolito (`cuentas`, `transferencias`, `beneficiarios`…) para que un lector reconozca el mismo negocio en ambos lados, **sin imponer** la estructura técnica del backend (`api/internal/web`) al frontend ni viceversa: el frontend se corta por flujos de usuario y composición de pantallas (p. ej. `movimientos` es una capacidad de lectura en `web` aunque en el backend el historial viva bajo `financialops`), y el backend no adopta cortes por pantallas.

**Precisión de la interfaz pública y de `shared/api`.** La interfaz pública de un feature es exhaustivamente: (a) sus **tipos públicos** de presentación, ya mapeados desde el contrato (el feature consume el contrato y expone modelos propios; ningún otro feature depende de los DTOs crudos del backend); (b) sus **componentes públicos**, reutilizables por `app/` o por otro feature vía esta interfaz; (c) sus **operaciones públicas** (las consultas y casos de uso que el feature ofrece a otros). Quedan fuera, por definición: su estado interno, su acceso HTTP directo, sus rutas/pantallas internas y cualquier símbolo bajo `internal/`.

`shared/api` es exclusivamente transporte: resuelve la URL base inyectada por `app/` según entorno; adjunta los headers que el contrato exige (correlación siempre; credenciales solo cuando el ADR de autenticación las defina — hoy no define ninguna); aplica la generación y custodia de claves de idempotencia y las llamadas de recuperación; mapea errores seguros a errores de presentación sin añadir información; y (de)serializa contra el contrato. `shared/api` **no** decide autorización, no valida reglas financieras, no reintenta operaciones de dinero por iniciativa propia y no conoce features: el flujo de usuario lo decide el feature, el resultado lo decide el backend.

**Confirmación de responsabilidad exclusiva del backend.** La autorización (quién puede ver u operar qué) y todas las reglas financieras (titularidad, operatividad de cuenta, moneda, fondos, atomicidad, idempotencia) permanecen **exclusivamente en el backend**, como hoy ocurre en sus servicios. El frontend puede hacer validaciones de presentación (formatos, ayudas de UX), que son siempre no autoritativas: ocultar una acción no autoriza ni deniega nada, y el backend revalida en cada llamada. Ningún feature, ni `shared/`, implementa decisiones de autorización ni de negocio financiero.

**Crecimiento gradual:** la primera etapa (banca personal) se construye feature a feature en el orden de la tabla — primero lectura (`cuentas`, `movimientos` sobre los `GET` existentes), después operaciones de dinero con la UX de recuperación de D6. Cada feature nueva nace autocontenida (interfaz pública + `internal/`), y ninguna refactoración de estructura se hace por anticipado: si una capacidad resulta demasiado grande, se subdivide por sub-capacidad del negocio con el mismo patrón, no por capas técnicas.

### D6. Comunicación frontend↔backend solo por la API REST existente, con contrato explícito

Esta decisión se adopta **con independencia de ADR-10**: aceptar este ADR-23 no acepta, presupone ni queda condicionado por ADR-10 (que permanece Proposed y podrá aceptarse, modificarse o supersederse por su propio trámite; si su resultado futuro contradijera esta sección, la contradicción se resolverá mediante un ADR posterior, no por interpretación retroactiva de este texto).

Lo que D6 decide es constatar y fijar el contrato **ya implementado** en los `web/` del backend: REST bajo el prefijo versionado `/api/v1`, errores seguros uniformes (401/403/404/409/422/500, sin revelar existencia de recursos ajenos), correlación de requests, e idempotencia con recuperación por clave+hash (`POST` con `Idempotency-Key`; `GET /*-operations/{key}` con `Idempotency-Key-Hash`). En adelante: (1) ninguna app frontend consume la base de datos ni internos del backend — solo este contrato; (2) el *mecanismo* de publicación del contrato (p. ej. OpenAPI generado desde el backend) sigue siendo decisión pendiente con ADR propio, porque esta sección decide la obligación del contrato, no su herramienta; (3) toda llamada de dinero trata el resultado desconocido consultando el endpoint de recuperación y nunca reenviando el `POST` a ciegas.

### D7. Paquetes compartidos: solo con segundo consumidor real

No se crean paquetes compartidos por anticipado, ni entre aplicaciones ni dentro de ellas más allá del `shared/` acotado de F5. Un paquete bajo `packages/` (p. ej. componentes UI compartidos, cliente API generado) solo nace cuando exista **evidencia**: una segunda aplicación que lo consume de verdad y duplicación comprobable que lo justifique (mismo criterio que ADR-14 para extracciones). Hasta entonces cada app es autocontenida. Cuando nazca un paquete, su API pública es su única frontera: las apps no importan internos de otro paquete ni entre sí.

### D8. Organización futura de `docs/` e `infra/`

- `docs/` se mantiene como está y crece por adición: `docs/adr/` (este ADR y sucesores), documentos de diseño por capacidad (`*-design.md`, existentes), `docs/risk-register.md` y cierres de fase. Se reserva `docs/architecture/` para diagramas globales cuando se creen, y `docs/api/` **solo** para el artefacto de contrato publicado (generado, nunca editado a mano como fuente paralela). No se reorganizan ni renombran los documentos existentes por este ADR.
- `infra/` se crea **cuando** exista su primer contenido real aprobado por ADR específico (p. ej. `infra/docker/` con PostgreSQL 16 para desarrollo/pruebas, o runbooks de despliegue). Mientras tanto no se crean carpetas vacías ni supuestos de despliegue. Secretos jamás en el repo: solo variables de entorno / secret manager, en cualquier entorno futuro.

### D9. Estrategia de implementación gradual

1. **Aprobación de este ADR** (y decisión separada sobre ADR-10/14; ADR-01 ya está Accepted con su adenda). Sin cambios de estructura.
2. **Contrato explícito**: adoptar el mecanismo de publicación de OpenAPI que se decida en ADR específico; el backend no cambia su comportamiento.
3. **Primera superficie lectora** (`apps/web`, entorno local de desarrollo): solo los features `cuentas` y `movimientos`, apoyados **exclusivamente** en los GET verificados —`GET /api/v1/accounts/{id}` y `GET /api/v1/accounts/{accountId}/movements`— más la lectura de `beneficiarios` (`GET /api/v1/beneficiaries`, `GET /api/v1/beneficiaries/{id}`) cuando su feature se ocupe, y los `GET /*-operations/{key}` de recuperación cuando correspondan. Esta fase **no** depende de: consulta de cliente, listado/búsqueda de cuentas por titular, endpoint dedicado de saldo, listado de operaciones ni consulta alguna de administración/auditoría — ninguno existe hoy; incorporarlos requerirá aprobación funcional y de API separada (decisión pendiente n.º 7), no este ADR. Limitación conocida de esta fase: la app opera con identificadores ya conocidos (p. ej. la cuenta creada o facilitada en el entorno de desarrollo); el descubrimiento de «mis cuentas» llegará con las decisiones de identidad y de API que lo habiliten.
4. **Identidad real** (etapa ya identificada como siguiente tras la Etapa 0; mecanismo pendiente de su propio ADR): recién aquí login/roles definitivos y retiro del stub `X-Actor-Id` del camino HTTP.
5. **Flujos de dinero** en `web` (`depositos`, `retiros`, `beneficiarios`, `transferencias`), con la UX de idempotencia/recuperación de D6.
6. **`apps/admin`** (features `clientes`, `cuentas`, `consultas`) y, solo si hay segundo consumidor, los primeros `packages/`.
7. **Infraestructura** bajo su ADR (compose local PG16, entornos, imagen, ventana de mantenimiento ya decidida para V13).
8. **Reubicación física opcional** del backend a `apps/api/` y cualquier extracción de módulos, solo con evidencia y ADR propio (criterio tipo ADR-14, aún Proposed).

Cada paso es aditivo respecto del backend: no mueve paquetes `com.bancoelcapital.*`, no toca migraciones ni reabre decisiones financieras cerradas.

## Decisiones pendientes (explícitamente NO adoptadas por este ADR)

1. **Tecnología frontend** (framework, lenguaje, build, estilos, librerías de componentes, testing —incluido el mecanismo que enforced F1/F2—) para `web` y `admin`: sin decisión. Que ADR-01 mencionara en sus notas un «contexto de stack futuro decidido en otra parte» (Jest/Playwright/Tailwind) —nota **supersedida** por la adenda A2 de ADR-01— no constó como aprobación vigente y no se asume.
2. **Mecanismo de autenticación** frontend↔backend (p. ej. OIDC con PKCE vs BFF con cookie) y todo el diseño de identidad real: su propio ADR, en la etapa siguiente ya identificada. En consecuencia, el feature transversal de identidad/sesión de D5 no se crea hasta entonces.
3. **Mecanismo concreto de contrato API** (generación automática de OpenAPI vs especificación manual previa) y política de versionado de compatibilidad más allá de `/api/v1`: su propio ADR.
4. **Infraestructura y despliegue**: hosting, imágenes, topologías por entorno, CI/CD de frontend: su propio ADR por materia. Nada de Kubernetes/microservicios: descartado por prematuro conforme a ADR-14.
5. **Tooling de monorepo** y gestor de paquetes frontend: diferidos hasta evidencia (D1/D7).
6. **Estado de ADR-10 y ADR-14** (Proposed): su aceptación es decisión separada; este ADR solo declara compatibilidad de dirección. ADR-01 ya está Accepted (con adenda) y no forma parte de esta pendiente.
7. **Endpoints de lectura nuevos** que un dashboard necesitaría (p. ej. consulta de cliente, listados): requieren aprobación funcional propia; no nacen de este ADR.

## Consecuencias

- **Easier:** crear `apps/web`/`apps/admin` sin discutir layout; cada superficie evoluciona y despliega en principio por separado; el backend permanece estable mientras el frontend madura; extracciones futuras tienen criterio objetivo. La organización por features hace visible el mapa funcional del negocio en el frontend y permite ocuparlo gradualmente, feature a feature.
- **Harder:** la disciplina de interfaces públicas y de no importar internos ajenos (F1–F4) exige revisión activa y verificación automatizada; el contrato explícito obliga a tratar la API como producto desde el primer frontend; la coexistencia de features con igual nombre en `web` y `admin` exige vigilar que no se confundan sus implementaciones (F6).
- **Trade-offs:** simplicidad inicial (backend en raíz, sin orquestador) frente a un futuro move mecánico a `apps/api/`; dos apps frontend duplican andamiaje y algo de código hasta que D7 justifique compartir; el encapsulamiento por feature puede añadir ceremonia en features muy pequeñas, aceptada a cambio de poder crecer sin acoplamiento.

## Alternativas consideradas

- **Backend a `apps/api/` ahora** — Rechazada por innecesaria hoy: churn en CI/historial sin ningún consumidor frontend todavía; el nombre destino queda fijado para cuando se haga.
- **Repositorios separados (polyrepo)** — Rechazada: coste de coordinación y de CI cruzada para un equipo/sistema único en esta etapa; el monolito modular ya separa por contrato.
- **Microfrontends / shell único web+admin** — Rechazada: mezcla audiencias y autorizaciones; la separación en dos aplicaciones es más simple y segura.
- **Frontend organizado por capas técnicas (`components/`, `services/`, `store/` globales)** — Rechazada para esta etapa: dispersa cada capacidad entre carpetas transversales, dificulta saber qué pertenece a cada funcionalidad y tiende a crear cajones compartidos con reglas de negocio coladas. Se prefiere el corte por features con `app/` componiendo y `shared/` acotado a lo agnóstico.
- **Espejar en el frontend la estructura `api/internal/web` del backend** — Rechazada como imposición: la coherencia buscada es conceptual (mismo vocabulario de negocio, F7), no de forma; las pantallas y flujos del cliente no coinciden 1:1 con los módulos del monolito.
- **Orquestación de monorepo desde el día uno (Nx/Turborepo)** — Diferida: sin grafo real que orquestar, añade complejidad sin señal que la justifique (criterio ADR-14).
- **Contrato API informal (DTOs leídos del código)** — Rechazada: deriva garantizada en cuanto exista un segundo consumidor; el contrato debe ser artefacto explícito (mecanismo pendiente).

## Notas

- Base factual verificada al redactar: monolito Maven único en raíz, módulos y límites ArchUnit actuales, REST `/api/v1` con 19 operaciones e idempotencia/recuperación, 9 GET verificados (`GET /api/v1/accounts/{id}`, `GET /api/v1/accounts/{accountId}/movements`, `GET /api/v1/beneficiaries`, `GET /api/v1/beneficiaries/{id}` y los cinco `GET /*-operations/{key}` de recuperación), perfiles `local`/`test`, CI GitHub Actions con gate PostgreSQL, 23 ADR incluido este borrador (Accepted: ADR-01, ADR-12 y ADR-17 a ADR-22), Fase 4.3 cerrada e integrada (PR #16/#17) y cierre documental de Etapa 0 integrado (PR #18, merge `a96d338`).
- Este ADR no modifica ADR-17 ni el empaquetado `api/internal/web` del backend, ni ninguna decisión financiera, de seguridad o de despliegue. La simetría buscada con el backend es de **principios** (features con interfaz pública e internos privados, como los módulos `api/internal` del monolito), no de carpetas idénticas.
