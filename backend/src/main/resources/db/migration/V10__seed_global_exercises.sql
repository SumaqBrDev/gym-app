-- Keep this migration transactional; do not set executeInTransaction=false: the seed lifts FORCE RLS and relies on the
-- transaction ending with it back on.
-- Starter global exercise catalog (exercise-catalog: Global catalog): every exercise has a name and a description in
-- es, en and pt-BR, a muscle group and equipment, and no media (the SUPERADMIN adds media later).
-- The owner is subject to row level security (FORCE), and nothing but the tenant transaction manager binds a tenant, so the
-- seed lifts the force for its own statements; the migration is one transaction and ends with the force back on.
alter table exercise no force row level security;
alter table exercise_translation no force row level security;

create temporary table seed on commit drop as
select gen_random_uuid() as id, v.* from (values
        ('chest', 'barbell', 'Press de banca', 'Empuje horizontal acostado con barra.', 'Bench press', 'Lying horizontal press with a barbell.', 'Supino reto', 'Empurrada horizontal deitado com barra.'),
        ('chest', 'bodyweight', 'Flexiones', 'Empuje con el peso del cuerpo desde el suelo.', 'Push-up', 'Bodyweight press from the floor.', 'Flexão de braço', 'Empurrada com o peso do corpo a partir do chão.'),
        ('chest', 'dumbbell', 'Aperturas con mancuernas', 'Apertura de brazos acostado con mancuernas.', 'Dumbbell fly', 'Lying arm opening movement with dumbbells.', 'Crucifixo com halteres', 'Abertura dos braços deitado com halteres.'),
        ('back', 'bodyweight', 'Dominadas', 'Tracción vertical colgado de una barra.', 'Pull-up', 'Vertical pull hanging from a bar.', 'Barra fixa', 'Puxada vertical pendurado em uma barra.'),
        ('back', 'barbell', 'Remo con barra', 'Tracción horizontal con el torso inclinado.', 'Barbell row', 'Horizontal pull with the torso bent over.', 'Remada curvada', 'Puxada horizontal com o tronco inclinado.'),
        ('back', 'cable', 'Jalón al pecho', 'Tracción vertical en polea alta.', 'Lat pulldown', 'Vertical pull on a high cable.', 'Puxada na frente', 'Puxada vertical na polia alta.'),
        ('shoulders', 'barbell', 'Press militar', 'Empuje vertical con barra de pie.', 'Overhead press', 'Standing vertical press with a barbell.', 'Desenvolvimento militar', 'Empurrada vertical em pé com barra.'),
        ('shoulders', 'dumbbell', 'Elevaciones laterales', 'Elevación lateral de brazos con mancuernas.', 'Lateral raise', 'Sideways arm raise with dumbbells.', 'Elevação lateral', 'Elevação lateral dos braços com halteres.'),
        ('biceps', 'dumbbell', 'Curl de bíceps', 'Flexión de codo con mancuernas.', 'Biceps curl', 'Elbow flexion with dumbbells.', 'Rosca direta', 'Flexão de cotovelo com halteres.'),
        ('triceps', 'cable', 'Extensión de tríceps en polea', 'Extensión de codo en polea alta.', 'Triceps pushdown', 'Elbow extension on a high cable.', 'Tríceps na polia', 'Extensão de cotovelo na polia alta.'),
        ('abs', 'bodyweight', 'Abdominales', 'Flexión de tronco acostado.', 'Crunch', 'Lying trunk flexion.', 'Abdominal', 'Flexão do tronco deitado.'),
        ('abs', 'bodyweight', 'Plancha', 'Sostener el cuerpo recto apoyado en antebrazos.', 'Plank', 'Hold the body straight resting on the forearms.', 'Prancha', 'Manter o corpo reto apoiado nos antebraços.'),
        ('quadriceps', 'barbell', 'Sentadilla', 'Flexión de cadera y rodillas con la barra a la espalda.', 'Back squat', 'Hip and knee flexion with the bar on the back.', 'Agachamento livre', 'Flexão de quadril e joelhos com a barra nas costas.'),
        ('quadriceps', 'machine', 'Prensa de piernas', 'Empuje de piernas en máquina inclinada.', 'Leg press', 'Leg push on an inclined machine.', 'Leg press', 'Empurrada de pernas em máquina inclinada.'),
        ('hamstrings', 'barbell', 'Peso muerto rumano', 'Bisagra de cadera con la barra cerca del cuerpo.', 'Romanian deadlift', 'Hip hinge with the bar close to the body.', 'Levantamento terra romeno', 'Dobradiça de quadril com a barra junto ao corpo.'),
        ('hamstrings', 'machine', 'Curl femoral', 'Flexión de rodilla en máquina.', 'Leg curl', 'Knee flexion on a machine.', 'Mesa flexora', 'Flexão de joelho na máquina.'),
        ('glutes', 'barbell', 'Empuje de cadera', 'Extensión de cadera con la espalda apoyada en un banco.', 'Hip thrust', 'Hip extension with the back resting on a bench.', 'Elevação pélvica', 'Extensão do quadril com as costas apoiadas em um banco.'),
        ('calves', 'machine', 'Elevación de talones', 'Elevación sobre las puntas de los pies.', 'Calf raise', 'Raise onto the balls of the feet.', 'Panturrilha em pé', 'Elevação sobre as pontas dos pés.'),
        ('full_body', 'kettlebell', 'Swing con kettlebell', 'Balanceo explosivo de cadera con una kettlebell.', 'Kettlebell swing', 'Explosive hip swing with a kettlebell.', 'Swing com kettlebell', 'Balanço explosivo do quadril com um kettlebell.'),
        ('cardio', 'other', 'Carrera continua', 'Trote sostenido a ritmo constante.', 'Steady run', 'Sustained jog at a constant pace.', 'Corrida contínua', 'Trote sustentado em ritmo constante.')
) as v(muscle, equipment, es_name, es_desc, en_name, en_desc, pt_name, pt_desc);

insert into exercise (id, muscle_group, equipment) select id, muscle, equipment from seed;

insert into exercise_translation (exercise_id, locale, name, description)
select id, 'es', es_name, es_desc from seed
union all
select id, 'en', en_name, en_desc from seed
union all
select id, 'pt-BR', pt_name, pt_desc from seed;

alter table exercise force row level security;
alter table exercise_translation force row level security;
