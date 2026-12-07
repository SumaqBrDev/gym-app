-- Rewrites the 60 starter descriptions (20 global exercises x es, en, pt-BR) with fuller original text: starting position,
-- execution, breathing, common mistakes and muscles worked (exercise-catalog: Exercise description). Plain paragraphs
-- separated by a blank line; at most 200 words and 2000 characters each.
-- Keep this migration transactional; do not set executeInTransaction=false: it lifts FORCE RLS for its own statements and
-- relies on the transaction ending with it back on.
-- Each row is matched by the English name against exactly one active global exercise and is rewritten only while its
-- description still equals the V10 text, so a description edited by a SUPERADMIN is never overwritten. One NOTICE names each skipped
-- row and a final one reports how many of the 60 were rewritten and skipped.
alter table exercise no force row level security;
alter table exercise_translation no force row level security;

create temporary table description_rewrite (en_name text not null, locale text not null, old_text text not null, new_text text not null) on commit drop;

insert into description_rewrite (en_name, locale, old_text, new_text) values
        ('Bench press', 'es', 'Empuje horizontal acostado con barra.',
'Acuéstate en un banco plano con los ojos bajo la barra, los pies firmes en el suelo, los omóplatos juntos y hacia abajo, y un arco natural leve en la zona lumbar. Toma la barra con un agarre algo más ancho que los hombros y sácala del soporte con los brazos estirados sobre los hombros.

Inhala y baja la barra de forma controlada hasta la parte media del pecho, con los antebrazos casi verticales y los codos a unos 45 a 70 grados del torso. Toca ligeramente sin rebotar, exhala y empuja la barra hacia arriba en una ligera diagonal hasta extender los brazos.

Los errores más comunes son rebotar la barra en el pecho, abrir los codos a 90 grados, levantar la cadera o los talones, doblar las muñecas hacia atrás y perder la tensión de los omóplatos. Si entrenas cerca de tu límite, usa un compañero o topes de seguridad.

Trabaja principalmente el pecho, la parte frontal del hombro y el tríceps, mientras la espalda alta y el abdomen estabilizan la posición.'),
        ('Bench press', 'en', 'Lying horizontal press with a barbell.',
'Lie on a flat bench with your eyes under the bar, feet flat on the floor, shoulder blades pulled together and down, and a slight natural arch in your lower back. Grip the bar a little wider than shoulder width and unrack it with straight arms over your shoulders.

Inhale and lower the bar under control to the middle of your chest, keeping your forearms roughly vertical and your elbows about 45 to 70 degrees from your torso. Touch lightly without bouncing, then exhale and press the bar back up along a slight diagonal until your arms are extended.

Common mistakes are bouncing the bar off the chest, flaring the elbows to 90 degrees, lifting the hips or heels, letting the wrists bend back, and losing shoulder blade tension. Use a spotter or safety arms when training near your limit.

The main muscles worked are the chest, the front of the shoulders and the triceps, with the upper back and core stabilizing the position.'),
        ('Bench press', 'pt-BR', 'Empurrada horizontal deitado com barra.',
'Deite em um banco reto com os olhos sob a barra, os pés firmes no chão, as escápulas aproximadas e para baixo e um leve arco natural na lombar. Segure a barra com uma pegada um pouco mais aberta que os ombros e retire-a do suporte com os braços estendidos acima dos ombros.

Inspire e desça a barra de forma controlada até o meio do peito, com os antebraços quase verticais e os cotovelos a cerca de 45 a 70 graus do tronco. Toque de leve, sem quicar, expire e empurre a barra para cima em uma leve diagonal até estender os braços.

Os erros mais comuns são quicar a barra no peito, abrir os cotovelos a 90 graus, levantar o quadril ou os calcanhares, dobrar os punhos para trás e perder a tensão das escápulas. Ao treinar perto do limite, use um parceiro ou apoios de segurança.

Trabalha principalmente o peitoral, a parte da frente dos ombros e o tríceps, enquanto a parte alta das costas e o abdômen estabilizam a posição.'),
        ('Push-up', 'es', 'Empuje con el peso del cuerpo desde el suelo.',
'Colócate en plancha alta con las manos un poco más abiertas que los hombros, los dedos separados y el cuerpo en línea recta desde la cabeza hasta los talones. Aprieta los glúteos y activa el abdomen para que la cadera no se hunda.

Inhala y flexiona los codos para bajar el pecho hacia el suelo, manteniéndolos a unos 45 grados del torso. Baja hasta que el pecho quede a pocos centímetros del suelo (o lo roce ligeramente), exhala y empuja el suelo hasta estirar los brazos. Si te resulta muy difícil, apoya las manos en un banco o las rodillas en el suelo; si es muy fácil, eleva los pies o haz una pausa abajo.

Los errores frecuentes son hundir la zona lumbar, elevar la cadera, abrir demasiado los codos, dejar caer la cabeza y no completar el recorrido.

El ejercicio trabaja el pecho, la parte frontal del hombro y el tríceps, mientras que el abdomen, los glúteos y los estabilizadores del hombro mantienen el cuerpo rígido.'),
        ('Push-up', 'en', 'Bodyweight press from the floor.',
'Start in a high plank with your hands slightly wider than your shoulders, fingers spread, and your body forming a straight line from head to heels. Squeeze your glutes and brace your abdomen so your hips do not sag.

Inhale and bend your elbows to lower your chest toward the floor, keeping them about 45 degrees from your torso. Lower until your chest is a couple of centimeters (about an inch) from the floor, then exhale and press the floor away until your arms are straight. If this is too hard, place your hands on a bench or drop to your knees; if it is too easy, raise your feet or add a pause at the bottom.

Common mistakes are a sagging lower back, hips piking up, flared elbows, a head that drops forward, and partial range of motion.

The movement works the chest, the front of the shoulders and the triceps, while the abdominals, glutes and shoulder stabilizers keep the body rigid.'),
        ('Push-up', 'pt-BR', 'Empurrada com o peso do corpo a partir do chão.',
'Fique em prancha alta com as mãos um pouco mais abertas que os ombros, os dedos separados e o corpo em linha reta da cabeça aos calcanhares. Contraia os glúteos e ative o abdômen para que o quadril não afunde.

Inspire e flexione os cotovelos para descer o peito em direção ao chão, mantendo-os a cerca de 45 graus do tronco. Desça até o peito ficar a poucos centímetros do chão, expire e empurre o chão até estender os braços. Se estiver difícil, apoie as mãos em um banco ou os joelhos no chão; se estiver fácil, eleve os pés ou faça uma pausa embaixo.

Os erros frequentes são afundar a lombar, empinar o quadril, abrir demais os cotovelos, deixar a cabeça cair e não completar a amplitude.

O exercício trabalha o peitoral, a parte da frente dos ombros e o tríceps, enquanto o abdômen, os glúteos e os estabilizadores do ombro mantêm o corpo rígido.'),
        ('Dumbbell fly', 'es', 'Apertura de brazos acostado con mancuernas.',
'Acuéstate en un banco plano con una mancuerna en cada mano, los pies en el suelo y los omóplatos apoyados en el banco. Sostén las pesas sobre el pecho con las palmas enfrentadas y una ligera flexión de codos que se mantiene fija durante toda la serie.

Inhala y abre los brazos en un arco amplio hasta sentir un estiramiento cómodo en el pecho, con las mancuernas a la altura del banco. Luego exhala y júntalas de nuevo siguiendo el mismo arco, como si abrazaras un árbol grande, sin que las pesas choquen entre sí.

Los errores habituales son usar demasiado peso, flexionar y extender los codos hasta convertir el movimiento en un press, bajar los brazos muy por debajo del banco y forzar el hombro, o arquear la espalda. Elige una carga ligera y prioriza el control.

Aísla el pecho con ayuda de la parte frontal del hombro, mientras los bíceps trabajan de forma isométrica para sostener el ángulo del codo.'),
        ('Dumbbell fly', 'en', 'Lying arm opening movement with dumbbells.',
'Lie on a flat bench with a dumbbell in each hand, feet on the floor and shoulder blades set against the bench. Press the weights above your chest with palms facing each other and a soft bend in your elbows that stays fixed throughout the set.

Inhale and open your arms in a wide arc until you feel a comfortable stretch across the chest, with the dumbbells about level with the bench. Then exhale and bring them back together along the same arc, as if hugging a large tree, stopping before the weights clack together.

Common mistakes are using too much weight, bending and straightening the elbows so the fly becomes a press, lowering the arms far below the bench and straining the shoulders, and arching the back. Choose a light load and prioritize control.

This exercise isolates the chest, with help from the front of the shoulders, while the biceps work isometrically to hold the elbow angle.'),
        ('Dumbbell fly', 'pt-BR', 'Abertura dos braços deitado com halteres.',
'Deite em um banco reto com um halter em cada mão, os pés no chão e as escápulas apoiadas no banco. Sustente os pesos acima do peito com as palmas voltadas uma para a outra e uma leve flexão nos cotovelos, que permanece fixa durante toda a série.

Inspire e abra os braços em um arco amplo até sentir um alongamento confortável no peitoral, com os halteres na altura do banco. Depois expire e aproxime-os novamente pelo mesmo arco, como se abraçasse uma árvore grande, sem deixar os pesos se chocarem.

Os erros comuns são usar carga excessiva, dobrar e esticar os cotovelos até transformar o movimento em um supino, descer os braços muito abaixo do banco e forçar o ombro, ou arquear as costas. Escolha uma carga leve e priorize o controle.

O exercício isola o peitoral, com ajuda da parte da frente dos ombros, enquanto os bíceps trabalham de forma isométrica para manter o ângulo do cotovelo.'),
        ('Pull-up', 'es', 'Tracción vertical colgado de una barra.',
'Cuélgate de una barra con agarre por encima, un poco más ancho que los hombros, con los brazos totalmente extendidos y las piernas ligeramente adelantadas. Antes de tirar, baja y junta los omóplatos para que los hombros no suban hacia las orejas.

Exhala y lleva los codos hacia las costillas hasta que la barbilla supere la barra, con el pecho abierto y el abdomen firme. Haz una breve pausa, inhala y baja de forma controlada hasta extender de nuevo los brazos. Si aún no puedes hacer una repetición completa, usa una banda elástica o practica solo la bajada lenta de tres a cinco segundos.

Los errores más comunes son balancearse, recortar el recorrido, empezar con los hombros encogidos, adelantar la barbilla forzando el cuello y soltarse rápido desde arriba.

Trabaja los grandes músculos de la espalda, sobre todo los dorsales, junto con los bíceps, los antebrazos, la parte posterior del hombro y el abdomen.'),
        ('Pull-up', 'en', 'Vertical pull hanging from a bar.',
'Hang from a bar with an overhand grip slightly wider than your shoulders, arms fully extended and legs slightly in front of you. Before pulling, draw your shoulder blades down and back so your shoulders are not shrugged to your ears.

Exhale and pull your elbows toward your ribs until your chin clears the bar, keeping your chest up and your core tight. Pause briefly, then inhale and lower yourself under control until your arms are straight again. If you cannot do a full repetition, use a resistance band or an eccentric-only lowering of three to five seconds.

Common mistakes are swinging or kipping, cutting the range of motion short, starting from a shrugged position, leading with the chin by craning the neck, and dropping quickly from the top.

The pull-up works the large muscles of the back, especially the lats, along with the biceps, forearms, rear shoulders and abdominals.'),
        ('Pull-up', 'pt-BR', 'Puxada vertical pendurado em uma barra.',
'Pendure-se na barra com pegada pronada, um pouco mais aberta que os ombros, com os braços totalmente estendidos e as pernas levemente à frente do corpo. Antes de puxar, leve as escápulas para baixo e para trás para que os ombros não subam em direção às orelhas.

Expire e leve os cotovelos em direção às costelas até o queixo passar da barra, mantendo o peito aberto e o abdômen firme. Faça uma pausa breve, inspire e desça com controle até estender os braços de novo. Se ainda não consegue fazer uma repetição completa, use uma faixa elástica ou treine apenas a descida lenta de três a cinco segundos.

Os erros mais comuns são balançar o corpo, encurtar a amplitude, começar com os ombros encolhidos, projetar o queixo forçando o pescoço e se soltar rápido no topo.

Trabalha os grandes músculos das costas, principalmente o grande dorsal, além dos bíceps, antebraços, parte de trás dos ombros e abdômen.'),
        ('Barbell row', 'es', 'Tracción horizontal con el torso inclinado.',
'Colócate con los pies a la anchura de la cadera y la barra sobre la mitad de los pies. Inclina el torso desde la cadera, con las rodillas ligeramente flexionadas, hasta unos 45 grados respecto al suelo; agarra la barra un poco más ancha que los hombros y mantén la columna neutra y el cuello alineado.

Activa el abdomen y exhala al llevar la barra hacia las costillas inferiores, empujando los codos hacia atrás y juntando los omóplatos. Haz una pausa breve, inhala y baja la barra con control hasta estirar los brazos, sin subir ni bajar el torso.

Los errores frecuentes son redondear la zona lumbar, incorporarse en cada repetición para impulsar el peso, acortar el recorrido, encoger los hombros y dejar que la barra se aleje del cuerpo. Reduce la carga si tu postura cambia.

El remo trabaja los dorsales, la espalda media y la parte posterior del hombro, con ayuda de los bíceps, mientras los erectores de la columna, los glúteos y los isquiotibiales sostienen la posición.'),
        ('Barbell row', 'en', 'Horizontal pull with the torso bent over.',
'Stand with your feet hip width apart and the bar over the middle of your feet. Hinge at the hips with soft knees until your torso is roughly 45 degrees to the floor, grip the bar slightly wider than your shoulders and keep your spine neutral and your neck in line with it.

Brace your abdomen and exhale as you pull the bar toward your lower ribs, driving your elbows back and squeezing your shoulder blades together. Pause for a moment, then inhale and lower the bar under control until your arms are straight, without letting your torso rise or drop.

Common mistakes are rounding the lower back, standing up with each repetition to swing the weight, shortening the pull, shrugging the shoulders, and letting the bar drift away from the body. Reduce the load if your posture changes.

The row works the lats, the middle back and the rear shoulders, with the biceps assisting and the spinal erectors, glutes and hamstrings holding the hinge position.'),
        ('Barbell row', 'pt-BR', 'Puxada horizontal com o tronco inclinado.',
'Posicione os pés na largura do quadril com a barra sobre o meio dos pés. Incline o tronco a partir do quadril, com os joelhos levemente flexionados, até cerca de 45 graus em relação ao chão; segure a barra com as mãos um pouco mais abertas que os ombros e mantenha a coluna neutra e o pescoço alinhado.

Ative o abdômen e expire ao puxar a barra em direção às costelas inferiores, levando os cotovelos para trás e aproximando as escápulas. Faça uma pausa curta, inspire e desça a barra com controle até estender os braços, sem subir nem descer o tronco.

Os erros frequentes são arredondar a lombar, levantar o tronco a cada repetição para dar impulso, encurtar a puxada, encolher os ombros e deixar a barra se afastar do corpo. Reduza a carga se a postura mudar.

A remada trabalha o grande dorsal, a região média das costas e a parte de trás dos ombros, com ajuda dos bíceps, enquanto os eretores da espinha, os glúteos e os posteriores de coxa sustentam a posição.'),
        ('Lat pulldown', 'es', 'Tracción vertical en polea alta.',
'Siéntate en la máquina con los muslos fijos bajo los rodillos y los pies apoyados en el suelo. Toma la barra con agarre por encima, algo más ancho que los hombros, inclínate ligeramente hacia atrás y eleva el pecho, con los brazos extendidos y los omóplatos suavemente hacia abajo.

Exhala y lleva la barra hacia la parte alta del pecho, empujando los codos hacia abajo y atrás y juntando los omóplatos al final. Mantén un instante, inhala y deja subir la barra de forma controlada hasta extender del todo los brazos y sentir el estiramiento de los dorsales.

Los errores comunes son bajar la barra por detrás de la nuca, inclinarse mucho hacia atrás y balancearse, usar impulso, encoger los hombros, apretar tanto el agarre que los antebrazos asumen el trabajo y dejar caer las pesas con un golpe arriba.

Trabaja los dorsales y la espalda media, con ayuda de los bíceps, los antebrazos y la parte posterior del hombro.'),
        ('Lat pulldown', 'en', 'Vertical pull on a high cable.',
'Sit at the machine with your thighs secured under the pads and your feet flat. Grab the bar with an overhand grip a little wider than your shoulders, lean back slightly and lift your chest, with your arms extended and your shoulder blades gently drawn down.

Exhale and pull the bar to your upper chest by driving your elbows down and back, squeezing your shoulder blades together at the bottom. Hold for a moment, then inhale and let the bar rise under control until your arms are fully extended and you feel a stretch in the lats.

Common mistakes are pulling the bar behind the neck, leaning far back and swinging, using momentum, shrugging the shoulders, gripping so hard that the forearms take over, and letting the weight stack slam at the top.

The exercise targets the lats and the middle back, with the biceps, forearms and rear shoulders assisting.'),
        ('Lat pulldown', 'pt-BR', 'Puxada vertical na polia alta.',
'Sente-se na máquina com as coxas presas sob os apoios e os pés apoiados no chão. Segure a barra com pegada pronada, um pouco mais aberta que os ombros, incline-se levemente para trás e eleve o peito, com os braços estendidos e as escápulas suavemente para baixo.

Expire e puxe a barra até a parte alta do peito, levando os cotovelos para baixo e para trás e aproximando as escápulas no final. Sustente por um instante, inspire e deixe a barra subir de forma controlada até estender totalmente os braços e sentir o alongamento do grande dorsal.

Os erros comuns são puxar a barra atrás da nuca, inclinar-se muito para trás e balançar, usar impulso, encolher os ombros, apertar tanto a pegada que os antebraços assumem o trabalho e deixar a pilha de pesos bater no topo.

O exercício trabalha o grande dorsal e a região média das costas, com ajuda dos bíceps, dos antebraços e da parte de trás dos ombros.'),
        ('Overhead press', 'es', 'Empuje vertical con barra de pie.',
'Colócate de pie con los pies a la anchura de la cadera y la barra apoyada en la parte alta del pecho y los hombros, con las manos justo fuera de los hombros y los codos algo por delante de la barra. Aprieta los glúteos, activa el abdomen y mantén las costillas hacia abajo para conservar la zona lumbar neutra.

Exhala mientras empujas la barra en línea recta hacia arriba, echando la cabeza un poco hacia atrás para liberar el recorrido y adelantándola bajo la barra cuando esta supere la frente. Termina con los brazos extendidos y la barra sobre la mitad de los pies. Inhala arriba o durante la bajada y devuelve la barra a los hombros con control.

Los errores habituales son arquear la espalda y convertir el movimiento en un press inclinado de pie, abrir las costillas, empujar la barra hacia delante en arco, doblar las muñecas y bajar con prisa.

Trabaja los hombros y el tríceps, mientras la parte alta del pecho, la espalda alta y el abdomen estabilizan el movimiento.'),
        ('Overhead press', 'en', 'Standing vertical press with a barbell.',
'Stand with your feet about hip width apart and the bar resting on your upper chest and front shoulders, hands just outside the shoulders and elbows slightly in front of the bar. Squeeze your glutes, brace your abdomen and keep your ribs down so your lower back stays neutral.

Exhale as you press the bar straight up, moving your head slightly back to clear the path and then pushing it forward under the bar once it passes the forehead. Finish with your arms locked out and the bar over the middle of your feet. Inhale at the top or while lowering, and bring the bar back to the shoulders in a controlled way.

Common mistakes are leaning back and turning the lift into a standing incline press, flaring the ribs, pressing the bar forward in an arc, bending the wrists, and rushing the descent.

The press works the shoulders and the triceps, with the upper chest, the upper back and the core stabilizing the lift.'),
        ('Overhead press', 'pt-BR', 'Empurrada vertical em pé com barra.',
'Fique em pé com os pés na largura do quadril e a barra apoiada na parte alta do peito e nos ombros, com as mãos logo fora dos ombros e os cotovelos um pouco à frente da barra. Contraia os glúteos, ative o abdômen e mantenha as costelas para baixo para preservar a lombar neutra.

Expire enquanto empurra a barra em linha reta para cima, levando a cabeça um pouco para trás para liberar o caminho e projetando-a para a frente, sob a barra, quando ela passar da testa. Termine com os braços estendidos e a barra sobre o meio dos pés. Inspire no topo ou durante a descida e traga a barra de volta aos ombros com controle.

Os erros habituais são arquear as costas e transformar o movimento em um supino inclinado em pé, abrir as costelas, empurrar a barra para a frente em arco, dobrar os punhos e descer com pressa.

O desenvolvimento trabalha os ombros e o tríceps, enquanto a parte alta do peito, a região superior das costas e o abdômen estabilizam o movimento.'),
        ('Lateral raise', 'es', 'Elevación lateral de brazos con mancuernas.',
'Colócate de pie con los pies a la anchura de la cadera y una mancuerna en cada mano a los lados del cuerpo, con las palmas hacia dentro. Mantén una ligera flexión de codos, los hombros relajados y el abdomen firme para no inclinarte hacia ningún lado.

Exhala y eleva ambos brazos hacia los lados, guiando el movimiento con los codos y no con las manos, hasta que los brazos queden casi paralelos al suelo. Haz una pausa breve arriba, inhala y baja las mancuernas despacio, en al menos dos segundos, hasta volver a los costados.

Los errores más comunes son balancear las pesas con todo el cuerpo, encoger los hombros hacia las orejas, subir las manos por encima de los codos, usar demasiado peso y girar los pulgares bruscamente hacia abajo. Es mejor un peso ligero con técnica estricta que uno pesado con impulso.

El ejercicio trabaja sobre todo la porción lateral del hombro, con ayuda del supraespinoso y la parte superior del trapecio.'),
        ('Lateral raise', 'en', 'Sideways arm raise with dumbbells.',
'Stand tall with your feet hip width apart, a dumbbell in each hand at your sides, palms facing in. Keep a slight bend in your elbows, your shoulders relaxed and your core braced so you do not lean to either side.

Exhale and raise both arms out to the sides, leading with the elbows rather than the hands, until your upper arms are about parallel to the floor. Pause for a moment at the top, then inhale and lower the dumbbells slowly, taking at least two seconds to return to your sides.

Common mistakes are swinging the weights with the whole body, shrugging the shoulders toward the ears, raising the hands above the elbows, going too heavy, and turning the thumbs sharply downward. A light weight with strict form works better than a heavy weight with momentum.

The exercise works mainly the lateral part of the shoulder, with the supraspinatus and upper trapezius assisting.'),
        ('Lateral raise', 'pt-BR', 'Elevação lateral dos braços com halteres.',
'Fique em pé com os pés na largura do quadril e um halter em cada mão ao lado do corpo, com as palmas voltadas para dentro. Mantenha uma leve flexão nos cotovelos, os ombros relaxados e o abdômen firme para não se inclinar para nenhum dos lados.

Expire e eleve os dois braços para os lados, conduzindo o movimento pelos cotovelos e não pelas mãos, até que os braços fiquem quase paralelos ao chão. Faça uma breve pausa no alto, inspire e desça os halteres devagar, em pelo menos dois segundos, até voltar às laterais do corpo.

Os erros mais comuns são balançar os pesos com o corpo todo, encolher os ombros em direção às orelhas, subir as mãos acima dos cotovelos, usar carga demais e girar os polegares bruscamente para baixo. Vale mais um peso leve com técnica rigorosa do que uma carga pesada com impulso.

O exercício trabalha principalmente a porção lateral do ombro, com ajuda da parte alta das costas e dos músculos do topo do ombro.'),
        ('Biceps curl', 'es', 'Flexión de codo con mancuernas.',
'Colócate de pie con los pies a la anchura de la cadera, una mancuerna en cada mano, los brazos a los lados y las palmas hacia delante. Mantén los codos pegados a las costillas, los hombros atrás y el abdomen firme para que el torso no se mueva.

Exhala y flexiona los codos para llevar las mancuernas hacia los hombros, sin dejar que los codos se adelanten. Aprieta el bíceps arriba, inhala y baja las pesas despacio, en unos dos a tres segundos, hasta extender por completo los brazos. Puedes hacer el curl con ambos brazos a la vez o alternándolos.

Los errores frecuentes son balancear el cuerpo para subir el peso, adelantar los codos, acortar la fase de bajada, doblar las muñecas y elegir una carga demasiado pesada para controlarla.

El curl trabaja el bíceps y el braquial, con ayuda de los músculos del antebrazo, mientras los hombros y el abdomen mantienen el cuerpo quieto.'),
        ('Biceps curl', 'en', 'Elbow flexion with dumbbells.',
'Stand with your feet hip width apart, a dumbbell in each hand, arms by your sides and palms facing forward. Keep your elbows close to your ribs, your shoulders back and your core braced so your torso does not move.

Exhale and bend your elbows to bring the dumbbells toward your shoulders, without letting the elbows drift forward. Squeeze the biceps at the top, then inhale and lower the weights slowly over about two to three seconds until your arms are fully extended. You can curl both arms together or alternate them.

Common mistakes are swinging the body to lift the weights, moving the elbows forward, cutting the lowering phase short, bending the wrists, and choosing a weight that is too heavy to control.

The curl works the biceps and the brachialis, with the forearm muscles assisting and the shoulders and core helping to keep the body still.'),
        ('Biceps curl', 'pt-BR', 'Flexão de cotovelo com halteres.',
'Fique em pé com os pés na largura do quadril, um halter em cada mão, os braços ao lado do corpo e as palmas voltadas para a frente. Mantenha os cotovelos junto às costelas, os ombros para trás e o abdômen firme para que o tronco não se mova.

Expire e flexione os cotovelos para levar os halteres em direção aos ombros, sem deixar os cotovelos avançarem. Contraia o bíceps no alto, inspire e desça os pesos devagar, em cerca de dois a três segundos, até estender completamente os braços. Você pode fazer a rosca com os dois braços juntos ou alternando.

Os erros frequentes são balançar o corpo para subir o peso, adiantar os cotovelos, encurtar a fase de descida, dobrar os punhos e escolher uma carga pesada demais para controlar.

A rosca trabalha o bíceps e o braquial, com ajuda dos músculos do antebraço, enquanto os ombros e o abdômen mantêm o corpo parado.'),
        ('Triceps pushdown', 'es', 'Extensión de codo en polea alta.',
'Colócate de pie frente a una polea alta con la barra o la cuerda, los pies a la anchura de la cadera y una leve inclinación del tronco desde la cadera. Sujeta el accesorio con los codos pegados a los costados y flexionados a unos 90 grados, los hombros abajo y el abdomen firme.

Exhala y empuja el accesorio hacia abajo hasta extender por completo los codos, apretando el tríceps al final. Mantén los brazos quietos para que solo se muevan los antebrazos. Luego inhala y deja subir el agarre de forma controlada hasta que los antebrazos pasen ligeramente la horizontal, sin que los codos se despeguen.

Los errores habituales son abrir los codos o adelantarlos, inclinarse sobre la barra para empujar con el peso del cuerpo, usar impulso, doblar las muñecas y no llegar a la extensión completa. Si necesitas mover el torso, reduce la carga.

El ejercicio aísla las tres cabezas del tríceps, mientras los antebrazos y el abdomen estabilizan.'),
        ('Triceps pushdown', 'en', 'Elbow extension on a high cable.',
'Stand facing a high cable with a straight bar or rope, feet hip width apart and a slight forward lean from the hips. Hold the attachment with your elbows pinned to your sides and bent to about 90 degrees, shoulders down and core braced.

Exhale and push the attachment down until your elbows are fully extended, squeezing the triceps at the bottom. Keep your upper arms still so only the forearms move. Then inhale and let the handle rise under control until your forearms are just past parallel to the floor, without letting the elbows lift.

Common mistakes are letting the elbows flare or drift forward, leaning over the bar to push with body weight, using momentum, bending the wrists, and stopping short of full extension. If you need to move your torso, lower the weight.

The exercise isolates the three heads of the triceps, with the forearms and the core working to stabilize.'),
        ('Triceps pushdown', 'pt-BR', 'Extensão de cotovelo na polia alta.',
'Fique em pé de frente para uma polia alta com a barra ou a corda, com os pés na largura do quadril e uma leve inclinação do tronco a partir do quadril. Segure o acessório com os cotovelos junto ao corpo e flexionados a cerca de 90 graus, os ombros para baixo e o abdômen firme.

Expire e empurre o acessório para baixo até estender completamente os cotovelos, contraindo o tríceps no final. Mantenha os braços parados para que apenas os antebraços se movam. Depois inspire e deixe a pegada subir de forma controlada até os antebraços passarem um pouco da horizontal, sem que os cotovelos se soltem.

Os erros habituais são abrir os cotovelos ou levar os cotovelos para a frente, inclinar-se sobre a barra para empurrar com o peso do corpo, usar impulso, dobrar os punhos e não chegar à extensão completa. Se precisar mover o tronco, reduza a carga.

O exercício isola as três cabeças do tríceps, enquanto os antebraços e o abdômen estabilizam.'),
        ('Crunch', 'es', 'Flexión de tronco acostado.',
'Acuéstate boca arriba con las rodillas flexionadas y los pies apoyados en el suelo, a la anchura de la cadera. Coloca las yemas de los dedos suavemente detrás de la cabeza o cruza los brazos sobre el pecho, con el cuello largo y un pequeño espacio entre la barbilla y el pecho.

Exhala mientras enrollas las costillas hacia la pelvis, despegando del suelo la cabeza y los omóplatos, y manteniendo la zona lumbar en contacto con la colchoneta. Haz una breve pausa arriba, inhala y baja despacio con control. El recorrido es corto; no hace falta incorporarse del todo.

Los errores más comunes son tirar del cuello con las manos, usar impulso, subir demasiado y hacer que trabajen los flexores de la cadera, aguantar la respiración y apurar las repeticiones. Prioriza la calidad sobre el número.

El abdominal trabaja sobre todo el recto abdominal, mientras los oblicuos ayudan a estabilizar el tronco.'),
        ('Crunch', 'en', 'Lying trunk flexion.',
'Lie on your back with your knees bent and your feet flat on the floor, hip width apart. Place your fingertips lightly behind your head or cross your arms over your chest, and keep your neck long, with a small space between chin and chest.

Exhale as you curl your ribs toward your pelvis, lifting your head and shoulder blades off the floor while your lower back stays in contact with the mat. Pause briefly at the top, then inhale and lower slowly with control. The movement is short; you do not need to sit all the way up.

Common mistakes are pulling on the neck with the hands, using momentum, sitting up too high so the hip flexors take over, holding your breath, and rushing through repetitions. Focus on quality rather than a high count.

The crunch works mainly the rectus abdominis, with the obliques helping to stabilize the trunk.'),
        ('Crunch', 'pt-BR', 'Flexão do tronco deitado.',
'Deite-se de costas com os joelhos flexionados e os pés apoiados no chão, na largura do quadril. Coloque as pontas dos dedos de leve atrás da cabeça ou cruze os braços sobre o peito, com o pescoço alongado e um pequeno espaço entre o queixo e o peito.

Expire enquanto enrola as costelas em direção à pelve, tirando do chão a cabeça e as escápulas e mantendo a lombar em contato com o colchonete. Faça uma breve pausa no alto, inspire e desça devagar, com controle. O movimento é curto; não é preciso sentar completamente.

Os erros mais comuns são puxar o pescoço com as mãos, usar impulso, subir demais e passar o trabalho para os flexores do quadril, prender a respiração e acelerar as repetições. Priorize a qualidade em vez da quantidade.

O abdominal trabalha principalmente o reto abdominal, enquanto os oblíquos ajudam a estabilizar o tronco.'),
        ('Plank', 'es', 'Sostener el cuerpo recto apoyado en antebrazos.',
'Apoya los antebrazos en el suelo con los codos justo bajo los hombros y los pies a la anchura de la cadera, apoyados en las puntas. Eleva el cuerpo hasta formar una línea recta desde la cabeza hasta los talones, con la mirada hacia el suelo y el cuello relajado.

Aprieta los glúteos, contrae el abdomen como si fueras a recibir un golpe suave y empuja los antebrazos contra el suelo. Respira de forma lenta y constante durante la posición en lugar de aguantar el aire. Empieza con series de 20 a 30 segundos y aumenta el tiempo solo si mantienes la misma alineación.

Los errores frecuentes son dejar caer la cadera, elevarla demasiado, encoger los hombros, contener la respiración, mirar al frente forzando el cuello y seguir cuando la técnica se pierde. Apoya las rodillas o acorta la serie si no logras mantener la línea recta.

La plancha trabaja el recto abdominal, los músculos profundos del abdomen, los oblicuos y los glúteos, con ayuda de los hombros y de la musculatura que recorre la columna.'),
        ('Plank', 'en', 'Hold the body straight resting on the forearms.',
'Place your forearms on the floor with your elbows directly under your shoulders and your feet hip width apart, resting on your toes. Lift your body into a straight line from head to heels, with your gaze toward the floor and your neck relaxed.

Squeeze your glutes, tighten your abdomen as if bracing for a light punch, and press your forearms into the floor. Breathe slowly and steadily through the hold instead of holding your breath. Start with sets of 20 to 30 seconds and increase the time only while keeping the same alignment.

Common mistakes are letting the hips sag, lifting them too high, shrugging the shoulders, holding the breath, looking forward and straining the neck, and continuing after the form breaks down. Drop to your knees or shorten the set if you cannot keep a straight line.

The plank works the rectus abdominis, the deep abdominal muscles, the obliques and the glutes, with the shoulders and the muscles along the spine helping to hold the position.'),
        ('Plank', 'pt-BR', 'Manter o corpo reto apoiado nos antebraços.',
'Apoie os antebraços no chão com os cotovelos logo abaixo dos ombros e os pés na largura do quadril, apoiados nas pontas. Eleve o corpo até formar uma linha reta da cabeça aos calcanhares, com o olhar voltado para o chão e o pescoço relaxado.

Contraia os glúteos, tensione o abdômen como se fosse receber um soco leve e pressione os antebraços contra o chão. Respire de forma lenta e constante durante a sustentação, sem prender o ar. Comece com séries de 20 a 30 segundos e aumente o tempo somente se mantiver o mesmo alinhamento.

Os erros frequentes são deixar o quadril cair, elevá-lo demais, encolher os ombros, prender a respiração, olhar para a frente forçando o pescoço e continuar quando a técnica se perde. Apoie os joelhos ou reduza a série se não conseguir manter a linha reta.

A prancha trabalha o reto abdominal, os músculos profundos do abdômen, os oblíquos e os glúteos, com ajuda dos ombros e da musculatura ao longo da coluna.'),
        ('Back squat', 'es', 'Flexión de cadera y rodillas con la barra a la espalda.',
'Apoya la barra sobre la parte alta de la espalda, en los músculos justo debajo de la base del cuello, con las manos algo más abiertas que los hombros. Sácala del soporte, da un paso atrás y coloca los pies a la anchura de los hombros, con las puntas ligeramente hacia fuera. Activa el abdomen y mantén el pecho alto.

Toma una respiración profunda y siéntate hacia abajo y un poco hacia atrás, flexionando cadera y rodillas a la vez, con las rodillas en la dirección de las puntas de los pies. Baja hasta que los muslos queden al menos paralelos al suelo, o hasta donde puedas sin perder la columna neutra. Empuja con todo el pie para subir y exhala al superar el punto más difícil o arriba, con la barra sobre la mitad del pie.

Los errores habituales son meter las rodillas hacia dentro, despegar los talones, redondear la zona lumbar abajo, inclinarse demasiado hacia delante y rebotar en el punto más bajo. Con cargas altas, usa topes de seguridad.

La sentadilla trabaja los cuádriceps y los glúteos, con apoyo de los isquiotibiales, los aductores, la zona lumbar y el abdomen.'),
        ('Back squat', 'en', 'Hip and knee flexion with the bar on the back.',
'Set the bar on your upper back, resting on the muscles just below the base of the neck, with your hands gripping it slightly wider than your shoulders. Unrack it, step back and place your feet about shoulder width apart with your toes turned slightly outward. Brace your abdomen and keep your chest up.

Take a deep breath and sit down and slightly back, bending hips and knees together while your knees track in line with your toes. Descend until your thighs are at least parallel to the floor or as deep as you can while keeping your spine neutral. Drive through the whole foot to stand up, exhaling after you pass the sticking point or at the top, with the bar over the middle of your feet.

Common mistakes are knees caving inward, heels lifting, rounding the lower back at the bottom, leaning forward too much, and bouncing out of the hole. Use safety bars when training heavy.

The squat works the quadriceps and the glutes, with the hamstrings, adductors, lower back and core supporting the lift.'),
        ('Back squat', 'pt-BR', 'Flexão de quadril e joelhos com a barra nas costas.',
'Apoie a barra na parte alta das costas, sobre os músculos logo abaixo da base do pescoço, com as mãos um pouco mais abertas que os ombros. Retire-a do suporte, dê um passo para trás e posicione os pés na largura dos ombros, com as pontas levemente voltadas para fora. Ative o abdômen e mantenha o peito erguido.

Faça uma inspiração profunda e sente-se para baixo e um pouco para trás, flexionando quadril e joelhos ao mesmo tempo, com os joelhos alinhados às pontas dos pés. Desça até as coxas ficarem pelo menos paralelas ao chão, ou até onde conseguir sem perder a coluna neutra. Empurre com o pé inteiro para subir e expire ao passar do ponto mais difícil ou no topo, com a barra sobre o meio dos pés.

Os erros habituais são deixar os joelhos caírem para dentro, tirar os calcanhares do chão, arredondar a lombar embaixo, inclinar-se demais para a frente e quicar no ponto mais baixo. Com cargas altas, use os apoios de segurança.

O agachamento trabalha o quadríceps e os glúteos, com apoio dos posteriores de coxa, dos adutores, da lombar e do abdômen.'),
        ('Leg press', 'es', 'Empuje de piernas en máquina inclinada.',
'Siéntate en la máquina con la espalda y la cadera bien apoyadas en el respaldo y coloca los pies en la plataforma a la anchura de los hombros, con las puntas ligeramente abiertas. Libera los seguros, sujeta las asas laterales y extiende las piernas sin bloquear las rodillas.

Inhala y baja la plataforma despacio hasta que las rodillas formen unos 90 grados, sin llegar a que la pelvis se despegue del respaldo, con la zona lumbar apoyada. Luego exhala y empuja con todo el pie hasta volver al inicio, deteniéndote justo antes de bloquear las rodillas.

Los errores más comunes son bajar tanto que la pelvis se despega del respaldo, bloquear las rodillas arriba, dejar que se junten hacia dentro, levantar los talones y cargar más peso del que puedes controlar. Nunca apoyes las manos en las rodillas para empujar.

La prensa trabaja los cuádriceps y los glúteos, con ayuda de los isquiotibiales y las pantorrillas.'),
        ('Leg press', 'en', 'Leg push on an inclined machine.',
'Sit in the machine with your back and hips firmly against the pad and place your feet on the platform about shoulder width apart, toes slightly turned out. Release the safety handles, hold the side grips and extend your legs without locking the knees.

Inhale and lower the platform slowly until your knees reach about 90 degrees, no deeper than your hips can stay flat on the seat, keeping your lower back against the backrest. Then exhale and push through your whole foot to return to the start, stopping just before your knees lock.

Common mistakes are lowering the platform so far that the pelvis curls off the pad, locking the knees at the top, letting the knees cave in, lifting the heels, and loading more weight than you can control. Never rest your hands on your knees to push.

The leg press works the quadriceps and the glutes, with the hamstrings and calves assisting.'),
        ('Leg press', 'pt-BR', 'Empurrada de pernas em máquina inclinada.',
'Sente-se na máquina com as costas e o quadril bem apoiados no encosto e coloque os pés na plataforma, na largura dos ombros, com as pontas levemente abertas. Solte as travas de segurança, segure as alças laterais e estenda as pernas sem travar os joelhos.

Inspire e desça a plataforma devagar até os joelhos formarem cerca de 90 graus, sem deixar o quadril sair do encosto, mantendo a lombar apoiada. Depois expire e empurre com o pé inteiro até voltar à posição inicial, parando pouco antes de travar os joelhos.

Os erros mais comuns são descer tanto que a pelve se descola do encosto, travar os joelhos no topo, deixá-los cair para dentro, levantar os calcanhares e usar mais carga do que consegue controlar. Nunca apoie as mãos nos joelhos para empurrar.

O leg press trabalha o quadríceps e os glúteos, com ajuda dos posteriores de coxa e das panturrilhas.'),
        ('Romanian deadlift', 'es', 'Bisagra de cadera con la barra cerca del cuerpo.',
'Colócate de pie con los pies a la anchura de la cadera, sosteniendo la barra frente a los muslos con agarre por encima justo fuera de las piernas. Mantén las rodillas ligeramente flexionadas, los hombros atrás, el pecho alto y la columna neutra desde la cabeza hasta el coxis.

Inhala y empuja la cadera hacia atrás en línea recta, dejando que la barra se deslice por los muslos y las espinillas mientras las rodillas casi no cambian de ángulo. Baja hasta sentir un estiramiento fuerte en los isquiotibiales, normalmente a media espinilla, sin redondear la espalda. Después exhala, lleva la cadera hacia delante y aprieta los glúteos para quedar erguido, con la barra siempre cerca de las piernas.

Los errores frecuentes son redondear la espalda, convertir el movimiento en una sentadilla flexionando demasiado las rodillas, alejar la barra del cuerpo, inclinarse hacia atrás arriba y mirar hacia el techo con el cuello extendido.

Trabaja los isquiotibiales y los glúteos, mientras los erectores de la columna, la espalda alta y los antebrazos sostienen la posición.'),
        ('Romanian deadlift', 'en', 'Hip hinge with the bar close to the body.',
'Stand with your feet hip width apart, holding the bar in front of your thighs with an overhand grip just outside the legs. Keep your knees softly bent, your shoulders back, your chest up and your spine neutral from head to tailbone.

Inhale and push your hips straight back, letting the bar slide down your thighs and shins while your knees stay almost fixed. Lower until you feel a strong stretch in your hamstrings, usually around mid-shin, without your back rounding. Then exhale, drive your hips forward and squeeze your glutes to stand tall, keeping the bar close to your legs the whole time.

Common mistakes are rounding the back, turning the movement into a squat by bending the knees too much, letting the bar drift away from the body, leaning back at the top, and looking up with the neck extended.

The exercise works the hamstrings and the glutes, with the spinal erectors, upper back and forearms working to hold the position.'),
        ('Romanian deadlift', 'pt-BR', 'Dobradiça de quadril com a barra junto ao corpo.',
'Fique em pé com os pés na largura do quadril, segurando a barra à frente das coxas com pegada pronada, logo fora das pernas. Mantenha os joelhos levemente flexionados, os ombros para trás, o peito erguido e a coluna neutra, da cabeça ao cóccix.

Inspire e empurre o quadril para trás em linha reta, deixando a barra deslizar pelas coxas e pelas canelas enquanto os joelhos quase não mudam de ângulo. Desça até sentir um forte alongamento nos posteriores de coxa, normalmente na altura do meio da canela, sem arredondar as costas. Depois expire, leve o quadril para a frente e contraia os glúteos para ficar ereto, mantendo a barra sempre próxima às pernas.

Os erros frequentes são arredondar as costas, transformar o movimento em um agachamento flexionando demais os joelhos, afastar a barra do corpo, inclinar-se para trás no topo e olhar para cima com o pescoço estendido.

Trabalha os posteriores de coxa e os glúteos, enquanto os eretores da espinha, a parte alta das costas e os antebraços sustentam a posição.'),
        ('Leg curl', 'es', 'Flexión de rodilla en máquina.',
'Ajusta la máquina para que el rodillo quede justo por encima de los talones y las rodillas coincidan con el eje de giro. Acuéstate boca abajo o siéntate, según el modelo, sujeta las asas y mantén la cadera apoyada en el respaldo.

Exhala y flexiona las rodillas para llevar el rodillo hacia los glúteos, apretando los isquiotibiales al final del movimiento. Haz una pausa breve, inhala y deja volver el rodillo despacio, en unos tres segundos, hasta casi estirar las piernas, sin apoyar las pesas entre repeticiones.

Los errores comunes son levantar la cadera del banco, usar impulso, cargar demasiado peso, acortar el recorrido y soltar el peso en la bajada. Si la cadera se eleva, reduce la carga.

El curl femoral aísla los isquiotibiales, con ayuda de las pantorrillas.'),
        ('Leg curl', 'en', 'Knee flexion on a machine.',
'Adjust the machine so the pad rests just above your heels and your knees line up with the machine''s axis of rotation. Lie face down or sit, depending on the model, hold the handles and keep your hips pressed against the seat or bench.

Exhale and bend your knees to bring the pad toward your glutes, squeezing the hamstrings at the end of the movement. Pause for a moment, then inhale and let the pad return slowly over about three seconds until your legs are almost straight, without letting the weight stack touch down between repetitions.

Common mistakes are lifting the hips off the bench, using momentum, going too heavy, cutting the range of motion short, and letting the weight drop on the way down. If your hips rise, lighten the load.

The leg curl isolates the hamstrings, with help from the calves.'),
        ('Leg curl', 'pt-BR', 'Flexão de joelho na máquina.',
'Ajuste a máquina para que o rolo fique logo acima dos calcanhares e os joelhos coincidam com o eixo de rotação. Deite de bruços ou sente-se, conforme o modelo, segure as alças e mantenha o quadril apoiado no encosto.

Expire e flexione os joelhos para levar o rolo em direção aos glúteos, contraindo os posteriores de coxa no final do movimento. Faça uma pausa breve, inspire e deixe o rolo voltar devagar, em cerca de três segundos, até quase estender as pernas, sem apoiar a pilha de pesos entre as repetições.

Os erros comuns são levantar o quadril do banco, usar impulso, carregar peso demais, encurtar a amplitude e soltar o peso na descida. Se o quadril subir, reduza a carga.

A mesa flexora isola os posteriores de coxa, com ajuda das panturrilhas.'),
        ('Hip thrust', 'es', 'Extensión de cadera con la espalda apoyada en un banco.',
'Siéntate en el suelo con la parte alta de la espalda apoyada en el borde de un banco estable, la barra sobre la cadera con una almohadilla para mayor comodidad y los pies en el suelo, a la anchura de la cadera. Flexiona las rodillas de modo que las espinillas queden verticales arriba y recoge ligeramente la barbilla.

Exhala y empuja con los talones para elevar la cadera hasta que el torso quede paralelo al suelo y los muslos y el tronco formen una línea recta, apretando con fuerza los glúteos arriba. Mantén un instante, inhala y baja la cadera de forma controlada hasta que el peso casi toque el suelo.

Los errores habituales son arquear la zona lumbar y abrir las costillas arriba, empujar con las puntas de los pies, colocar los pies demasiado cerca o lejos del cuerpo, meter las rodillas hacia dentro y bajar con prisa. Termina el movimiento con los glúteos, no con la columna.

El empuje de cadera trabaja principalmente los glúteos, con ayuda de los isquiotibiales, los aductores y el abdomen.'),
        ('Hip thrust', 'en', 'Hip extension with the back resting on a bench.',
'Sit on the floor with your upper back against the edge of a stable bench, the bar over your hips with a pad for comfort, and your feet flat on the floor about hip width apart. Bend your knees so that your shins are vertical at the top of the movement, and tuck your chin slightly.

Exhale and drive through your heels to lift your hips until your torso is parallel to the floor and your thighs and trunk form a straight line, squeezing your glutes hard at the top. Hold for a moment, then inhale and lower your hips under control until the weight nearly touches the floor.

Common mistakes are arching the lower back and flaring the ribs at the top, pushing with the toes, placing the feet too close or too far from the body, letting the knees cave in, and rushing the lowering. Finish the movement with the glutes, not the spine.

The hip thrust works the glutes primarily, with the hamstrings, adductors and core assisting.'),
        ('Hip thrust', 'pt-BR', 'Extensão do quadril com as costas apoiadas em um banco.',
'Sente-se no chão com a parte alta das costas apoiada na borda de um banco estável, a barra sobre o quadril com uma almofada para conforto e os pés no chão, na largura do quadril. Flexione os joelhos de modo que as canelas fiquem verticais no alto e recolha levemente o queixo.

Expire e empurre com os calcanhares para elevar o quadril até o tronco ficar paralelo ao chão e as coxas e o tronco formarem uma linha reta, contraindo os glúteos com força no alto. Sustente por um instante, inspire e desça o quadril de forma controlada até o peso quase tocar o chão.

Os erros habituais são arquear a lombar e abrir as costelas no alto, empurrar com a ponta dos pés, posicionar os pés muito perto ou muito longe do corpo, deixar os joelhos caírem para dentro e descer com pressa. Termine o movimento com os glúteos, não com a coluna.

A elevação pélvica trabalha principalmente os glúteos, com ajuda dos posteriores de coxa, dos adutores e do abdômen.'),
        ('Calf raise', 'es', 'Elevación sobre las puntas de los pies.',
'Colócate en la máquina con la parte delantera de los pies en el borde de la plataforma, los talones en el aire y las almohadillas sobre los hombros. Mantén las rodillas estiradas sin bloquearlas, el torso erguido y los pies apuntando al frente o ligeramente hacia fuera.

Exhala y sube todo lo que puedas sobre las puntas, apretando las pantorrillas arriba durante un segundo. Luego inhala y baja los talones despacio hasta sentir un estiramiento profundo, con una breve pausa abajo antes de la siguiente repetición. Un recorrido lento y completo importa más que la carga.

Los errores más comunes son rebotar abajo, usar un recorrido corto, flexionar las rodillas para hacer trampa, girar los tobillos hacia dentro o hacia fuera y apurar las repeticiones. Mantén el movimiento fluido y controlado.

El ejercicio trabaja los músculos de la pantorrilla, sobre todo el gemelo, con ayuda del sóleo, especialmente cuando las rodillas están algo flexionadas.'),
        ('Calf raise', 'en', 'Raise onto the balls of the feet.',
'Stand on the machine with the balls of your feet on the platform edge, heels hanging off, and the pads resting on your shoulders. Keep your knees straight but not locked, your torso upright and your feet pointing forward or slightly outward.

Exhale and rise as high as you can on your toes, squeezing the calves at the top for a second. Then inhale and lower your heels slowly until you feel a deep stretch, and pause briefly at the bottom before the next repetition. A slow, full range of motion matters more than the load.

Common mistakes are bouncing at the bottom, using a short range of motion, bending the knees to cheat, rolling the ankles inward or outward, and rushing the repetitions. Keep the movement smooth and controlled.

The exercise works the calf muscles, mainly the gastrocnemius, with the soleus helping, especially when the knees are slightly bent.'),
        ('Calf raise', 'pt-BR', 'Elevação sobre as pontas dos pés.',
'Posicione-se na máquina com a parte da frente dos pés na borda da plataforma, os calcanhares soltos no ar e as almofadas apoiadas nos ombros. Mantenha os joelhos estendidos, sem travar, o tronco ereto e os pés voltados para a frente ou levemente para fora.

Expire e suba o máximo que conseguir sobre as pontas dos pés, contraindo as panturrilhas no alto por um segundo. Depois inspire e desça os calcanhares devagar até sentir um alongamento profundo, com uma breve pausa embaixo antes da próxima repetição. Uma amplitude lenta e completa vale mais que a carga.

Os erros mais comuns são quicar embaixo, usar amplitude curta, flexionar os joelhos para facilitar, girar os tornozelos para dentro ou para fora e acelerar as repetições. Mantenha o movimento fluido e controlado.

O exercício trabalha os músculos da panturrilha, principalmente o gastrocnêmio, com ajuda do sóleo, sobretudo quando os joelhos estão um pouco flexionados.'),
        ('Kettlebell swing', 'es', 'Balanceo explosivo de cadera con una kettlebell.',
'Colócate con los pies algo más abiertos que los hombros y la kettlebell en el suelo, unos 30 centímetros delante de ti. Inclina el tronco desde la cadera con la espalda plana, toma el asa con ambas manos y lleva la pesa hacia atrás, como si pasaras un balón hacia atrás entre las piernas.

Exhala con fuerza mientras empujas la cadera hacia delante y te pones de pie, dejando que el impulso de la cadera, y no de los brazos, lleve la kettlebell hasta la altura del pecho. Arriba, los glúteos y el abdomen están firmes y los brazos relajados. Inhala mientras la pesa cae y guíala de vuelta entre los muslos, flexionando otra vez la cadera para la siguiente repetición.

Los errores frecuentes son hacer una sentadilla en lugar de una bisagra de cadera, levantar la pesa con los brazos y los hombros, redondear la espalda, inclinarse hacia atrás arriba y dejar que la pesa te arrastre hacia delante. Empieza con poco peso y aprende primero la bisagra de cadera.

El swing trabaja los glúteos, los isquiotibiales y la zona lumbar, con participación del abdomen, los hombros y el agarre.'),
        ('Kettlebell swing', 'en', 'Explosive hip swing with a kettlebell.',
'Stand with your feet slightly wider than your shoulders, with the kettlebell on the floor about a foot in front of you. Hinge at the hips, keep your back flat and grab the handle with both hands, then hike the bell back between your legs like a football snap.

Exhale sharply as you drive your hips forward and stand up tall, letting the momentum from your hips, not your arms, send the kettlebell to about chest height. At the top, your glutes and abdomen are tight and your arms are relaxed. Inhale as the bell falls and guide it back between your thighs, hinging again for the next repetition.

Common mistakes are squatting instead of hinging, lifting the bell with the arms and shoulders, rounding the back, leaning backward at the top, and letting the bell pull you forward. Start light and learn the hip hinge first.

The swing works the glutes, the hamstrings and the lower back, with the core, shoulders and grip also engaged.'),
        ('Kettlebell swing', 'pt-BR', 'Balanço explosivo do quadril com um kettlebell.',
'Posicione os pés um pouco mais abertos que os ombros, com o kettlebell no chão, cerca de 30 centímetros à frente. Incline o tronco a partir do quadril com as costas retas, segure a alça com as duas mãos e lance o peso para trás, como se passasse uma bola para trás, entre as pernas.

Expire com força enquanto empurra o quadril para a frente e fica em pé, deixando que o impulso do quadril, e não dos braços, leve o kettlebell até a altura do peito. No alto, os glúteos e o abdômen ficam firmes e os braços relaxados. Inspire enquanto o peso cai e conduza-o de volta entre as coxas, flexionando o quadril de novo para a próxima repetição.

Os erros frequentes são agachar em vez de fazer a dobradiça de quadril, levantar o peso com os braços e os ombros, arredondar as costas, inclinar-se para trás no alto e deixar o peso puxar você para a frente. Comece com pouca carga e aprenda primeiro a dobradiça de quadril.

O swing trabalha os glúteos, os posteriores de coxa e a lombar, com participação do abdômen, dos ombros e da pegada.'),
        ('Steady run', 'es', 'Trote sostenido a ritmo constante.',
'Mantente erguido con la mirada al frente, los hombros relajados y los brazos flexionados a unos 90 grados. Inclínate muy ligeramente hacia delante desde los tobillos, mantén el abdomen activado de forma suave y apoya el pie bajo el cuerpo, no lejos por delante.

Busca una cadencia cómoda, de unos 160 a 180 pasos por minuto en muchos corredores, con pasos rápidos y ligeros. Respira con un ritmo, por ejemplo inhalando durante tres pasos y exhalando durante dos, usando nariz y boca. Elige un ritmo en el que aún puedas hablar con frases cortas y comienza con un calentamiento de cinco a diez minutos caminando o trotando suave.

Los errores más comunes son salir demasiado rápido, dar zancadas demasiado largas, encoger los hombros, apretar los puños, contener la respiración y aumentar la distancia con demasiada rapidez. Sube el volumen semanal de forma gradual y descansa si aparece dolor.

Correr trabaja los cuádriceps, los isquiotibiales, los glúteos y las pantorrillas, mientras el abdomen, el corazón y los pulmones trabajan de forma continua.'),
        ('Steady run', 'en', 'Sustained jog at a constant pace.',
'Stand tall with your gaze ahead, your shoulders relaxed and your arms bent at about 90 degrees. Lean very slightly forward from the ankles, keep your core lightly engaged and land with your foot under your body rather than far in front of you.

Aim for a comfortable cadence, around 160 to 180 steps per minute for many runners, with quick, light steps. Breathe in a rhythm, for example inhaling for three steps and exhaling for two, using both nose and mouth. Choose a pace at which you could still speak in short sentences, and begin with a gentle warm-up walk or jog of five to ten minutes.

Common mistakes are starting too fast, overstriding, hunching the shoulders, clenching the fists, holding the breath, and increasing distance too quickly. Raise your weekly volume gradually and rest when pain appears.

Running works the quadriceps, hamstrings, glutes and calves, with the core and the heart and lungs working continuously.'),
        ('Steady run', 'pt-BR', 'Trote sustentado em ritmo constante.',
'Mantenha-se ereto com o olhar à frente, os ombros relaxados e os braços flexionados a cerca de 90 graus. Incline-se muito levemente para a frente a partir dos tornozelos, mantenha o abdômen ativo de forma suave e apoie o pé sob o corpo, não longe à frente.

Busque uma cadência confortável, em torno de 160 a 180 passos por minuto para muitos corredores, com passadas rápidas e leves. Respire em um ritmo, por exemplo inspirando durante três passos e expirando durante dois, usando nariz e boca. Escolha um ritmo em que ainda consiga falar frases curtas e comece com um aquecimento de cinco a dez minutos de caminhada ou trote leve.

Os erros mais comuns são começar rápido demais, dar passadas longas demais, encolher os ombros, fechar os punhos com força, prender a respiração e aumentar a distância depressa demais. Aumente o volume semanal de forma gradual e descanse se surgir dor.

A corrida trabalha o quadríceps, os posteriores de coxa, os glúteos e as panturrilhas, enquanto o abdômen, o coração e os pulmões atuam de forma contínua.');

create temporary table description_target on commit drop as
select min(e.id::text)::uuid as exercise_id, t.name as en_name
from exercise e
         join exercise_translation t on t.exercise_id = e.id and t.locale = 'en'
where e.gym_id is null
  and e.archived_at is null
group by t.name
having count(*) = 1;

create temporary table description_done (en_name text not null, locale text not null) on commit drop;

do
$$
    declare
        rewritten integer;
        skipped   integer;
        missed    record;
    begin
        with updated as (
            update exercise_translation t
                set description = r.new_text
                from description_rewrite r
                    join description_target g on g.en_name = r.en_name
                where t.exercise_id = g.exercise_id
                    and t.locale = r.locale
                    and t.description = r.old_text
                returning r.en_name, r.locale)
        insert
        into description_done
        select en_name, locale
        from updated;
        get diagnostics rewritten = row_count;
        select count(*) - rewritten into skipped from description_rewrite;
        for missed in select w.en_name, w.locale
                      from description_rewrite w
                      where not exists (select 1 from description_done d where d.en_name = w.en_name and d.locale = w.locale)
                      order by w.en_name, w.locale
            loop
                raise notice 'skipped en_name=% locale=%', missed.en_name, missed.locale;
            end loop;
        raise notice 'exercise descriptions rewritten: %, skipped (edited or unmatched): %', rewritten, skipped;
    end
$$;

alter table exercise force row level security;
alter table exercise_translation force row level security;
