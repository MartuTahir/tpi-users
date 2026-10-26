# Entrar con Google

Google entra a una cuenta que ya existe. No crea cuentas, no reemplaza al correo institucional y no sirve para buscar la cuenta: la cuenta se reconoce por el identificador que Google le asigna a la persona (el `sub`), nunca por el texto del correo, que puede cambiar. Entrar con Google **no pide código**.

Para poder entrar hay que vincular Google una vez, desde el perfil, con la sesión iniciada con el correo institucional y la contraseña. El correo secundario es otro tema y está en [flujos-correo-secundario.md](flujos-correo-secundario.md).

## Vincular Google

La persona elige su cuenta de Google. El sistema comprueba que lo que llegó es auténtico: la firma es de Google, no está vencido, es para esta aplicación y Google da el correo por verificado. Un correo escrito a mano no alcanza.

Después se aplican estas reglas, en orden. Si una falla, no se manda ningún código y no se guarda nada:

1. La cuenta puede entrar. Una cuenta pendiente de activar no vincula.
2. La cuenta no tiene ya un Google vinculado.
3. Esa cuenta de Google no está en otra cuenta activa.
4. El correo de Google no es institucional ni de un subdominio institucional, y no es el secundario (verificado o no) de otra cuenta.
5. Si ya hay otro correo secundario, se avisa que va a ser reemplazado y la persona tiene que aceptarlo. Si no acepta, no cambia nada.

Si todo está bien, llega un código de 6 dígitos al correo institucional. El mensaje dice qué cuenta de Google se quiere vincular y que, si es la persona, use el código. Recién cuando el código es correcto queda guardado el vínculo; hasta entonces no hay nada guardado en la cuenta. Un código incorrecto o vencido no guarda nada.

Al confirmar, el correo de Google pasa a ser el secundario, ya verificado. Si había otro secundario, se suelta. No se manda ningún enlace de verificación a ese Gmail porque Google ya demostró que el buzón es de esa persona. Si el secundario ya era ese mismo Gmail, no se duplica, pero el código institucional se pide igual.

Este código no pisa al código de inicio de sesión ni al del secundario, y al revés.

## Entrar

Con **Continuar con Google**, desde cualquier computadora, el sistema busca la cuenta activa que tenga ese Google vinculado.

- Si no hay ninguna, no entra, no se crea una cuenta y no se dice de quién es el correo: se pide entrar con el institucional y vincular desde el perfil. Pasa lo mismo si ese Gmail es el secundario de alguien: el secundario no sirve para entrar.
- Si la cuenta todavía no activó el correo institucional, responde lo mismo que el inicio de sesión con contraseña y no hay sesión.
- Si puede entrar, se abre la misma sesión que después de un código correcto: mismas cookies y mismo historial de accesos. **No se manda ningún código** a ningún buzón.

Hay un límite de intentos por cuenta de Google, para que no sirva para probar tokens sin parar.

Si Google informa otro correo para la misma cuenta, el ingreso sigue siendo válido y el secundario se actualiza al correo nuevo, verificado. Si el correo nuevo es institucional o ya lo tiene otra cuenta, no se entra y el vínculo no se borra: hay que desvincular y volver a vincular cuando el correo sirva.

## Desvincular

Desde la sesión institucional se puede sacar el Google. Eso solo quita la forma de entrar: el Gmail sigue como secundario verificado, hasta que la persona lo quite o lo cambie. Después de desvincular, **Continuar con Google** con esa cuenta vuelve a decir que no está vinculada.

## Cómo se afectan Google y el secundario

Se puede tener solo Google, solo el secundario, los dos o ninguno. Cuando están los dos son el mismo correo, y quitar uno no borra el otro. La excepción es la cuenta cuyo correo principal es un Gmail y vincula ese mismo Gmail: ahí Google **no** pasa a ser el secundario, que queda libre y es independiente. Ver el apartado siguiente.

| Si la persona... | Qué pasa con Google | Qué pasa con el secundario |
|---|---|---|
| Vincula Google sin tener secundario | Queda vinculado. | Ese Gmail pasa a ser el secundario, ya verificado y sin enlace. |
| Vincula Google teniendo otro secundario | Queda vinculado, si acepta el aviso de reemplazo. | Se suelta el anterior y queda el Gmail. Si no acepta, no cambia nada. |
| Desvincula Google | Se borra el vínculo. | Sigue activo y verificado. |
| Quita el secundario | Sigue vinculado: se puede seguir entrando con Google. | Queda vacío. |

### Cuando el correo principal es el Gmail de Google

Si la cuenta se creó con `ana@gmail.com` como correo principal y vincula Google con ese mismo Gmail, Google queda vinculado pero **no se guarda como secundario**. Así la cuenta nunca tiene tres correos: el principal y, si quiere, un secundario.

| Si la persona... | Qué pasa con Google | Qué pasa con el secundario |
|---|---|---|
| Vincula Google con el mismo Gmail del principal | Queda vinculado. El código llega a ese mismo Gmail. | No cambia: sigue vacío, o con el que ya tenía, sin aviso de reemplazo. |
| Agrega o cambia el secundario | Sigue vinculado, sin aviso de desvinculación. | Queda con su propia verificación por enlace. No lo verifica Google. |
| Quita el secundario | Sigue vinculado. | Queda vacío. |
| Desvincula Google | Se borra el vínculo. | No cambia. |
| Google informa después otra dirección | No se actualiza: la dirección que cuenta es la del correo principal. Es a propósito, no un error. | No cambia. |

Vincular con un Gmail **distinto** del principal funciona como en la tabla anterior: ese Gmail pasa a ser el secundario. Un correo institucional como principal no se puede vincular como Google.
| Carga un secundario distinto del de Google | Se desvincula, pero antes hay que aceptarlo. | El correo nuevo queda guardado, pendiente de verificar con su enlace. |
| Vuelve a cargar el mismo Gmail de Google | No se desvincula y no hay aviso. | Con el código institucional queda verificado, sin enlace. |

El aviso de que Google se desvincula aparece después de escribir el correo y solo si es distinto del de Google. Vale también cuando el secundario estaba vacío. Si la persona no lo acepta, no se manda ningún código y Google sigue vinculado. Si lo acepta pero el código es incorrecto, Google también sigue vinculado.

Cargar un correo, aunque sea un Gmail, nunca vincula Google por sí solo.

## Qué se publica

Cada cambio del vínculo se publica en Kafka, en la misma transacción que el cambio. Los datos de cada evento están en [KAFKA-EVENT-CONTRACTS.md](KAFKA-EVENT-CONTRACTS.md).

| Qué pasa | Qué se publica |
|---|---|
| Se confirma el código y queda vinculado | `GOOGLE_ACCOUNT_LINKED`, con el correo que se soltó si lo había. |
| Se desvincula, o se acepta cambiar a otro secundario | `GOOGLE_ACCOUNT_UNLINKED`, con el correo de Google que se va. |
| Google informa otro correo para la misma cuenta y el secundario lo sigue | `GOOGLE_ACCOUNT_EMAIL_UPDATED`, con el correo anterior y el nuevo. |
| Se pide el código para vincular | El mail `EMAIL_GOOGLE_LINK_CODE`, solo al correo institucional. |

Nunca se publica el token de Google.
