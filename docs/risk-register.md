# Registro de riesgos y decisiones pendientes

Este registro mantiene explícitos los riesgos que NO se cerraron en la Fase 4.3
(D1-D7) y el resultado de la auditoría R-1 a R-10. El cierre técnico de Fase 4.3
resuelve R-1, R-3 y R-4 y deja R-2 aceptado con residuales abiertos; R-5 a R-10 quedan aplazados y A-1 a A-8 conservan
el estado de la tabla inferior. Al cierre formal de la Etapa 0, el propietario ratificó los residuales R-2, aceptó la evidencia CI del gate PostgreSQL y declaró A-7 no aplicable (ver adenda en `docs/phase-4.3-closure.md`). No crea aprobaciones, no cambia el estado de
ningún ADR y no debe interpretarse como aceptación de una fase futura.

## Resultado del cierre técnico de Fase 4.3

| ID | Riesgo / hallazgo | Estado final | Evidencia | Residual aceptado |
|---|---|---|---|---|
| R-1 | Contaminación entre esquemas PostgreSQL de prueba | Resuelto (verificado en CI) | `TransferPostgresMigrationTest` crea esquemas aislados y los elimina en `@AfterEach`; las consultas de catálogo de `TransferPostgresSchemaTest` y `WithdrawalPostgresSchemaTest` filtran por `current_schema()`. Jobs `postgres` de PR #16 (runs 39680503731/39680554049) y PR #17 (39857872972/39857975580) en éxito en CI, incluida la guarda de cero tests omitidos; la suite ejecutada incluye `TransferPostgresMigrationTest`. | Sin verificación pendiente: verificado en CI sobre `postgres:16-alpine` (Testcontainers). |
| R-2 | Evidencia persistida del destino directo | Aceptado con residuales abiertos | V13 añade `destination_account_id` a `transfer_operation_idempotency`; el servicio lo persiste en `CONFIRMED` y `REJECTED` directos, lo deja `NULL` en beneficiario y lo compara en replay cuando existe. | Las filas directas pre-V13 no se backfillean: siguen en política hash-only. Un `direct` histórico sin destino no puede actualizarse sin inventar evidencia. El hueco preexistente de una fila nueva con todo `NULL` no se cierra con C, trigger ni marcador. Ratificado al cierre de Etapa 0: la política de no-backfill (filas pre-V13 hash-only) y la constraint `NOT VALID` quedan como estado final bajo el diseño actual; el hueco todo-`NULL` se acepta solo temporalmente y su corrección es obligatoria antes de cualquier despliegue productivo (a planificar en una etapa posterior). |
| R-3 | Orden documentado de idempotencia y bloqueos | Resuelto documentalmente | `docs/transfer-design.md` y ADR-21 describen el lookup temprano no decisivo y el re-check decisivo después de ambos locks y de las dos piernas, antes de persistir operación/movimientos/idempotencia/auditoría. | El orden real no cambió; solo se corrigió la documentación para reflejarlo. |
| R-4 | Semántica `REQUIRED` / `REQUIRES_NEW` | Resuelto documentalmente | `docs/transfer-design.md` distingue rechazos ordinarios dentro de `writeTx` de las rutas `REQUIRES_NEW`: rechazo tras segunda pierna, auditoría de conflicto y recarga del ganador. | Un llamador con transacción ambiente sigue determinando aislamiento y rollback final; no se promete más de lo documentado. |
| R-5 a R-10 | Hallazgos no bloqueantes de la auditoría previa | Diferido | No bloquean el cierre técnico acordado; no se amplió el alcance ni se reabrieron sin autorización. | Deben reevaluarse al retomar el proyecto; el detalle permanece en el informe de auditoría previo. |

### Residuales de R-2 que no se convierten en normalidad

- Las filas pre-V13 con `path = 'direct'` y `destination_account_id IS NULL` son legado
  real: se leen y se replayan por hash, pero no se reparan.
- `CHECK ... NOT VALID` omite la validación inicial de filas existentes, pero
  PostgreSQL lo aplica a todo `INSERT` y `UPDATE` nuevo. No identifica ni etiqueta
  filas históricas.
- Una fila nueva con `path`, `source`, `beneficiary`, `destination`, `amount` y
  `currency` todos `NULL` todavía pasa la rama histórica de V11. V13 no cierra ese
  hueco; aceptado solo temporalmente al cierre de Etapa 0 y requiere corrección en una etapa posterior, obligatoriamente antes de cualquier despliegue productivo.
- Las filas de V11-Phase 3 son todas `NULL` pero no son históricas; no deben
  confundirse con el legado. V13 tampoco las clasifica.
- Un escritor antiguo que inserte un `direct` sin destino fallará con la restricción
  activa. Decidido al cierre de Etapa 0: para la primera versión se utilizará una ventana de mantenimiento que garantice una sola versión escritora activa; no se permitirá la convivencia de escritores antiguos y nuevos durante la transición V13.

| ID | Riesgo / decisión pendiente | Estado | Por qué queda fuera | Evidencia o condición para cerrarlo |
|---|---|---|---|---|
| A-1 | Comportamiento ante fallo de la auditoría de conflictos | Abierto | Requiere una decisión independiente sobre si un conflicto debe devolver `409` cuando la auditoría no puede confirmarse. | ADR-11 y el flujo `TransferService.conflict` documentan la dependencia; hace falta una decisión explícita y pruebas de fallo de auditoría. |
| A-2 | Autenticación real y confianza en `X-Actor-Id` | Abierto | El proyecto sigue con el stub de identidad; `X-Actor-Id` es falsificable. | ADR-09 y el trabajo futuro de identidad. No se mitiga con cambios de transferencia. |
| A-3 | Entropía y custodia de claves de idempotencia | Abierto | ADR-06 mantiene la política de generación/custodia como OPEN; Fase 4.3 no la modifica. | Decisión normativa sobre CSPRNG (p. ej. >=122 bits), transporte TLS, tratamiento bearer y no reutilización. |
| A-4 | Protección de ramas y configuración remota | Abierto | No se alteró la configuración de GitHub ni la protección de `main`. | Verificación y aplicación fuera del repositorio; no se afirma que esté configurada. |
| A-5 | Funcionalidades bancarias nuevas | Fuera de alcance | La autorización D1-D7 no incluye FX, comisiones, límites, sobregiro, reversos, rails externos ni otros productos. | Requiere aprobación de producto y diseño separados. |
| A-6 | Fase 5 | No aprobada | No existe una decisión que cree o acepte una Fase 5. | Aprobación humana explícita con alcance y criterios propios. |
| A-7 | Filas históricas que incumplen V12 | NO APLICABLE (declarado por el propietario) | V12 falla de forma cerrada si encuentra `CONFIRMED` con `operation_id` nulo. No repara, borra ni reescribe evidencia histórica. | El propietario declara que Banco El Capital nunca ha tenido una base de datos con operaciones reales ni datos históricos anteriores a V12 (solo entornos de desarrollo y pruebas). El SQL de inventario no se ejecutó y no se afirma conteo alguno. El script se conserva solo por si alguna vez se designa una base diagnóstica autorizada; el preflight fail-closed de V12 permanece como protección. Cualquier reparación requeriría autorización y evidencia propia. |
| A-8 | Transacción ambiente del llamador | Limitación documentada | `REQUIRED` permite que el llamador determine el aislamiento efectivo y el rollback final; el servicio solo fija `READ_COMMITTED` cuando abre su propia transacción. | Pruebas de rollback del llamador y de aislamiento administrado; no se promete una garantía más fuerte de la documentada. |

## Límites de este registro

- No duplica riesgos ya descritos en ADRs aceptados; los referencia.
- No marca ningún riesgo como cerrado sin evidencia verificable en el repositorio.
- No autoriza implementación, migraciones, cambios de rama ni despliegues.
